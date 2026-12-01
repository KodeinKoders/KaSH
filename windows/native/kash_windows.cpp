// What Windows does that Java cannot, for KaSH: the notifications of the system (toasts, through WinRT), KaSH as a program that Windows starts
// when the user logs in (the Run key of the registry), and the windows that a click does not activate. Called through FFM from
// windows/src/main/kotlin/app/kash/windows/Windows.kt; built by the `buildWindowsLibrary` task of windows/build.gradle.kts with Visual Studio's
// compiler (C++/WinRT comes with the Windows SDK).
//
// No exception may leave a function of this file: it would cross into the JVM, which it would take down. Every one is caught, and the function
// says that it failed.

#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <objbase.h>
#include <shobjidl.h>
#include <psapi.h>

#include <cstdint>
#include <cstdio>
#include <map>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include <winrt/Windows.Data.Xml.Dom.h>
#include <winrt/Windows.Foundation.Collections.h>
#include <winrt/Windows.Foundation.h>
#include <winrt/Windows.UI.Notifications.h>

using namespace winrt;
using namespace winrt::Windows::Data::Xml::Dom;
using namespace winrt::Windows::UI::Notifications;

#define KASH_EXPORT extern "C" __declspec(dllexport)

typedef void (*kash_string_callback)(const char *);

namespace {

std::wstring widen(const char *utf8) {
    if (utf8 == nullptr || *utf8 == 0) return {};
    int length = MultiByteToWideChar(CP_UTF8, 0, utf8, -1, nullptr, 0);
    if (length <= 0) return {};
    std::wstring result(static_cast<size_t>(length - 1), L'\0');
    MultiByteToWideChar(CP_UTF8, 0, utf8, -1, result.data(), length);
    return result;
}

std::string narrow(std::wstring_view wide) {
    if (wide.empty()) return {};
    int length = WideCharToMultiByte(CP_UTF8, 0, wide.data(), static_cast<int>(wide.size()), nullptr, 0, nullptr, nullptr);
    std::string result(static_cast<size_t>(length), '\0');
    WideCharToMultiByte(CP_UTF8, 0, wide.data(), static_cast<int>(wide.size()), result.data(), length, nullptr, nullptr);
    return result;
}

// WinRT needs COM on the thread that calls it: the threads of the JVM that call this file have none (AWT's own has a single-threaded apartment,
// which is fine too). Once per thread, never undone: the threads live as long as the process.
void ensureApartment() {
    thread_local bool done = false;
    if (done) return;
    done = true;
    // S_OK, S_FALSE (already), or RPC_E_CHANGED_MODE (a single-threaded apartment already): all of them let WinRT be called.
    CoInitializeEx(nullptr, COINIT_MULTITHREADED);
}

// A tag or a group of a toast is 64 characters at most: KaSH's identifiers (a service's id, a contact's name) are longer, and are given their
// hash (FNV-1a, 64 bits, in hexadecimal) there. The whole identifier is in the toast's `launch`, which a click gives back.
std::wstring hashOf(const std::string &value) {
    uint64_t hash = 14695981039346656037ULL;
    for (unsigned char c : value) {
        hash ^= c;
        hash *= 1099511628211ULL;
    }
    wchar_t buffer[17];
    swprintf(buffer, 17, L"%016llx", static_cast<unsigned long long>(hash));
    return buffer;
}

std::wstring xmlEscaped(const std::wstring &text) {
    std::wstring result;
    result.reserve(text.size());
    for (wchar_t c : text) {
        switch (c) {
            case L'&': result += L"&amp;"; break;
            case L'<': result += L"&lt;"; break;
            case L'>': result += L"&gt;"; break;
            case L'"': result += L"&quot;"; break;
            case L'\'': result += L"&apos;"; break;
            default:
                // What XML 1.0 does not allow (control characters but tab and line feeds) would make the whole toast invalid.
                if (c < 0x20 && c != L'\t' && c != L'\n' && c != L'\r') result += L' ';
                else result += c;
        }
    }
    return result;
}

// The file's URI that a toast's image is given (`file:///C:/…`).
std::wstring fileUri(const std::wstring &path) {
    std::wstring uri = L"file:///";
    for (wchar_t c : path) uri += c == L'\\' ? L'/' : c;
    return uri;
}

std::mutex lock;
std::wstring applicationId;
kash_string_callback callback = nullptr;
ToastNotifier notifier{nullptr};
std::wstring markReadTitle = L"Mark as read";
std::wstring markReadByOpeningTitle = L"Mark as read (by opening it)";

// The toasts shown by this launch, by their tag, oldest first: a toast whose object is let go of may not say that it was clicked any more.
std::vector<std::pair<std::wstring, ToastNotification>> shown;
constexpr size_t KEPT_TOASTS = 256;

void setString(HKEY root, const std::wstring &key, const wchar_t *name, const std::wstring &value) {
    RegSetKeyValueW(root, key.c_str(), name, REG_SZ, value.c_str(), static_cast<DWORD>((value.size() + 1) * sizeof(wchar_t)));
}

// What the toast's click (or its button's) gives: its arguments, to KaSH, on the thread that WinRT calls it on.
void activated(const winrt::Windows::Foundation::IInspectable &args) {
    auto activation = args.try_as<ToastActivatedEventArgs>();
    if (!activation) return;
    std::string arguments = narrow(activation.Arguments());
    kash_string_callback target;
    {
        std::lock_guard guard(lock);
        target = callback;
    }
    if (target != nullptr) target(arguments.c_str());
}

}  // namespace

// Registers the application [id] (its AppUserModelID) with its [name] and its [icon] (a PNG's path, or empty) for the current user, which an
// application that is not packaged (MSIX) needs to show toasts, and starts giving [onActivated] the arguments of the toasts that are clicked:
// 1 when the notifications can be shown, 0 otherwise.
KASH_EXPORT int kash_notifications_start(const char *id, const char *name, const char *icon, kash_string_callback onActivated) {
    try {
        ensureApartment();
        std::wstring aumid = widen(id);
        std::wstring key = L"Software\\Classes\\AppUserModelId\\" + aumid;
        setString(HKEY_CURRENT_USER, key, L"DisplayName", widen(name));
        std::wstring iconPath = widen(icon);
        if (!iconPath.empty()) setString(HKEY_CURRENT_USER, key, L"IconUri", iconPath);
        ToastNotifier created = ToastNotificationManager::CreateToastNotifier(aumid);
        std::lock_guard guard(lock);
        applicationId = aumid;
        notifier = created;
        callback = onActivated;
        return 1;
    } catch (...) {
        return 0;
    }
}

// Whether the user lets KaSH show notifications: 2 yes, 1 no (turned off for KaSH, for every application, or by a policy), -1 not started.
KASH_EXPORT int kash_notifications_authorization() {
    try {
        ensureApartment();
        ToastNotifier current{nullptr};
        {
            std::lock_guard guard(lock);
            current = notifier;
        }
        if (!current) return -1;
        return current.Setting() == NotificationSetting::Enabled ? 2 : 1;
    } catch (...) {
        return -1;
    }
}

// The titles of the buttons that mark a conversation as read: by its plugin ([direct]), or by opening it ([byOpening]).
KASH_EXPORT void kash_notifications_set_mark_read_titles(const char *direct, const char *byOpening) {
    std::lock_guard guard(lock);
    markReadTitle = widen(direct);
    markReadByOpeningTitle = widen(byOpening);
}

// Shows the toast [identifier] (one per message) of the group [thread] (a contact's), whose click gives [thread] back, and its button [markRead]
// (0 none, 1 its plugin's, 2 by opening the conversation) `mark-read:` and [thread]. [image] is the path of a PNG (the service's icon), or empty.
KASH_EXPORT void kash_notifications_post(
    const char *identifier, const char *thread, const char *title, const char *subtitle, const char *body, int sound, int markRead, const char *image
) {
    try {
        ensureApartment();
        ToastNotifier current{nullptr};
        std::wstring button;
        {
            std::lock_guard guard(lock);
            current = notifier;
            button = markRead == 1 ? markReadTitle : markReadByOpeningTitle;
        }
        if (!current) return;
        std::wstring group = widen(thread);
        std::wstring xml = L"<toast launch=\"" + xmlEscaped(group) + L"\"><visual><binding template=\"ToastGeneric\">";
        xml += L"<text hint-maxLines=\"1\">" + xmlEscaped(widen(title)) + L"</text>";
        std::wstring text = widen(body);
        if (!text.empty()) xml += L"<text>" + xmlEscaped(text) + L"</text>";
        std::wstring attribution = widen(subtitle);
        if (!attribution.empty()) xml += L"<text placement=\"attribution\">" + xmlEscaped(attribution) + L"</text>";
        std::wstring picture = widen(image);
        if (!picture.empty()) xml += L"<image placement=\"appLogoOverride\" src=\"" + xmlEscaped(fileUri(picture)) + L"\"/>";
        xml += L"</binding></visual>";
        if (!sound) xml += L"<audio silent=\"true\"/>";
        if (markRead == 1 || markRead == 2) {
            xml += L"<actions><action content=\"" + xmlEscaped(button) + L"\" arguments=\"" + xmlEscaped(L"mark-read:" + group) +
                   L"\" activationType=\"foreground\"/></actions>";
        }
        xml += L"</toast>";
        XmlDocument document;
        document.LoadXml(xml);
        ToastNotification toast(document);
        std::wstring tag = hashOf(identifier == nullptr ? std::string() : std::string(identifier));
        toast.Tag(tag);
        toast.Group(hashOf(thread == nullptr ? std::string() : std::string(thread)));
        toast.Activated([](ToastNotification const &, winrt::Windows::Foundation::IInspectable const &args) {
            try {
                activated(args);
            } catch (...) {
            }
        });
        current.Show(toast);
        std::lock_guard guard(lock);
        shown.emplace_back(tag, toast);
        if (shown.size() > KEPT_TOASTS) shown.erase(shown.begin());
    } catch (...) {
    }
}

// Takes every toast of the group [thread] away, from the screen and from the notification center.
KASH_EXPORT void kash_notifications_remove(const char *thread) {
    try {
        ensureApartment();
        std::wstring aumid;
        {
            std::lock_guard guard(lock);
            aumid = applicationId;
        }
        if (aumid.empty()) return;
        std::wstring group = hashOf(thread == nullptr ? std::string() : std::string(thread));
        ToastNotificationManager::History().RemoveGroup(group, aumid);
        std::lock_guard guard(lock);
        std::erase_if(shown, [&](const auto &entry) {
            try {
                return entry.second.Group() == group;
            } catch (...) {
                return false;
            }
        });
    } catch (...) {
    }
}

// The groups (`launch`) of KaSH's toasts that the notification center still shows, those of the last launches too, separated by U+001F, in
// [buffer] of [size] bytes: the length that they take (more than [size] when they do not fit, and nothing is written), -1 when Windows did not say.
KASH_EXPORT int kash_notifications_delivered(char *buffer, int size) {
    try {
        ensureApartment();
        std::wstring aumid;
        {
            std::lock_guard guard(lock);
            aumid = applicationId;
        }
        if (aumid.empty()) return -1;
        std::string result;
        for (auto const &toast : ToastNotificationManager::History().GetHistory(aumid)) {
            auto launch = toast.Content().DocumentElement().GetAttribute(L"launch");
            if (launch.empty()) continue;
            result += narrow(launch);
            result += '\x1F';
        }
        int length = static_cast<int>(result.size());
        if (length < size) {
            memcpy(buffer, result.c_str(), result.size() + 1);
        }
        return length;
    } catch (...) {
        return -1;
    }
}

namespace {
const wchar_t *RUN_KEY = L"Software\\Microsoft\\Windows\\CurrentVersion\\Run";
const wchar_t *APPROVED_KEY = L"Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\StartupApproved\\Run";
}  // namespace

// Whether Windows starts KaSH ([name], the value of the Run key) when the user logs in: 0 no, 1 yes, 2 registered but turned off by the user
// (Task Manager's Startup apps, Settings › Apps › Startup), 3 registered for another program than [command] (another copy of KaSH).
KASH_EXPORT int kash_login_item_status(const char *name, const char *command) {
    std::wstring value = widen(name);
    wchar_t data[2048];
    DWORD size = sizeof(data);
    if (RegGetValueW(HKEY_CURRENT_USER, RUN_KEY, value.c_str(), RRF_RT_REG_SZ, nullptr, data, &size) != ERROR_SUCCESS) return 0;
    if (_wcsicmp(data, widen(command).c_str()) != 0) return 3;
    // What the user turned off: a binary value whose first byte is odd (2 and 6 are on, 3 and 7 off). None is on.
    BYTE approved[64];
    DWORD approvedSize = sizeof(approved);
    if (RegGetValueW(HKEY_CURRENT_USER, APPROVED_KEY, value.c_str(), RRF_RT_REG_BINARY, nullptr, approved, &approvedSize) == ERROR_SUCCESS &&
        approvedSize > 0 && (approved[0] & 1) != 0) {
        return 2;
    }
    return 1;
}

// Makes Windows start [command] when the user logs in ([enabled]), or not: 1 when it is done. Turned on, what the user may have turned off before
// is forgotten (KaSH's own setting is what they turn on now).
KASH_EXPORT int kash_login_item_set(const char *name, const char *command, int enabled) {
    std::wstring value = widen(name);
    if (enabled) {
        std::wstring data = widen(command);
        if (RegSetKeyValueW(HKEY_CURRENT_USER, RUN_KEY, value.c_str(), REG_SZ, data.c_str(), static_cast<DWORD>((data.size() + 1) * sizeof(wchar_t))) !=
            ERROR_SUCCESS) {
            return 0;
        }
        RegDeleteKeyValueW(HKEY_CURRENT_USER, APPROVED_KEY, value.c_str());
        return 1;
    }
    LSTATUS status = RegDeleteKeyValueW(HKEY_CURRENT_USER, RUN_KEY, value.c_str());
    RegDeleteKeyValueW(HKEY_CURRENT_USER, APPROVED_KEY, value.c_str());
    return status == ERROR_SUCCESS || status == ERROR_FILE_NOT_FOUND ? 1 : 0;
}

namespace {
struct WindowSearch {
    DWORD process;
    std::wstring title;
    std::vector<HWND> found;
};

BOOL CALLBACK collect(HWND window, LPARAM parameter) {
    auto *search = reinterpret_cast<WindowSearch *>(parameter);
    DWORD process = 0;
    GetWindowThreadProcessId(window, &process);
    if (process != search->process) return TRUE;
    wchar_t title[256];
    int length = GetWindowTextW(window, title, 256);
    if (length >= 0 && search->title == std::wstring(title, static_cast<size_t>(length))) search->found.push_back(window);
    return TRUE;
}

std::vector<HWND> windowsTitled(const char *title) {
    WindowSearch search{GetCurrentProcessId(), widen(title), {}};
    EnumWindows(collect, reinterpret_cast<LPARAM>(&search));
    return search.found;
}
}  // namespace

// Makes KaSH's windows titled [title] not activate KaSH when they are clicked (WS_EX_NOACTIVATE), and keeps them out of the taskbar
// (WS_EX_TOOLWINDOW): the number of windows changed.
KASH_EXPORT int kash_window_make_nonactivating(const char *title) {
    int changed = 0;
    for (HWND window : windowsTitled(title)) {
        LONG_PTR style = GetWindowLongPtrW(window, GWL_EXSTYLE);
        LONG_PTR wanted = style | WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW;
        if (wanted == style) continue;
        SetWindowLongPtrW(window, GWL_EXSTYLE, wanted);
        SetWindowPos(window, nullptr, 0, 0, 0, 0, SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_FRAMECHANGED);
        changed++;
    }
    return changed;
}

// Brings KaSH's window titled [title] to the front and activates it, as a click on one of KaSH's notifications should: Windows lets a process
// take the foreground only when it has the user's last input (a click on a window that does not activate it may not count), so the input of the
// window in front is attached to this thread for the time of the call, as Windows allows. 1 when the window is in front.
KASH_EXPORT int kash_window_to_front(const char *title) {
    auto found = windowsTitled(title);
    if (found.empty()) return 0;
    HWND window = found.front();
    if (IsIconic(window)) ShowWindow(window, SW_RESTORE);
    HWND foreground = GetForegroundWindow();
    DWORD foregroundThread = foreground != nullptr ? GetWindowThreadProcessId(foreground, nullptr) : 0;
    DWORD thread = GetCurrentThreadId();
    bool attached = foregroundThread != 0 && foregroundThread != thread && AttachThreadInput(thread, foregroundThread, TRUE);
    BringWindowToTop(window);
    SetForegroundWindow(window);
    if (attached) AttachThreadInput(thread, foregroundThread, FALSE);
    return GetForegroundWindow() == window ? 1 : 0;
}

// Asks the user for a folder in Windows' own dialog (IFileOpenDialog, FOS_PICKFOLDERS) titled [title], over KaSH's window in front: its path in
// [buffer] of [size] bytes (UTF-8), and its length; 0 when the user cancelled, more than [size] when it does not fit, -1 when the dialog could not
// be shown. Waits for the user: the dialog runs on a thread of its own, in the single-threaded apartment that it needs.
KASH_EXPORT int kash_choose_folder(const char *title, char *buffer, int size) {
    std::wstring caption = widen(title);
    HWND owner = GetForegroundWindow();
    DWORD ownerProcess = 0;
    if (owner != nullptr) GetWindowThreadProcessId(owner, &ownerProcess);
    if (ownerProcess != GetCurrentProcessId()) owner = nullptr;
    int result = -1;
    std::string chosen;
    std::thread dialogThread([&] {
        if (FAILED(CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED | COINIT_DISABLE_OLE1DDE))) return;
        IFileOpenDialog *dialog = nullptr;
        if (SUCCEEDED(CoCreateInstance(CLSID_FileOpenDialog, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&dialog)))) {
            FILEOPENDIALOGOPTIONS options = 0;
            dialog->GetOptions(&options);
            dialog->SetOptions(options | FOS_PICKFOLDERS | FOS_FORCEFILESYSTEM | FOS_PATHMUSTEXIST);
            if (!caption.empty()) dialog->SetTitle(caption.c_str());
            HRESULT shown = dialog->Show(owner);
            if (shown == HRESULT_FROM_WIN32(ERROR_CANCELLED)) {
                result = 0;
            } else if (SUCCEEDED(shown)) {
                IShellItem *item = nullptr;
                if (SUCCEEDED(dialog->GetResult(&item))) {
                    PWSTR path = nullptr;
                    if (SUCCEEDED(item->GetDisplayName(SIGDN_FILESYSPATH, &path))) {
                        chosen = narrow(path);
                        result = static_cast<int>(chosen.size());
                        CoTaskMemFree(path);
                    }
                    item->Release();
                }
            }
            dialog->Release();
        }
        CoUninitialize();
    });
    dialogThread.join();
    if (result > 0 && result < size) memcpy(buffer, chosen.c_str(), chosen.size() + 1);
    return result;
}

namespace {
// The JVM's handler of exceptions (`topLevelExceptionFilter`, which jvm.dll exports), once taken out of the vectored handlers.
PVECTORED_EXCEPTION_HANDLER jvmFilter = nullptr;

// Where jvm.dll is in memory.
uintptr_t jvmStart = 0;
uintptr_t jvmEnd = 0;

// Whether the JVM is to see [exception]: the faults of the processor and the system's errors (an NTSTATUS of the error severity that is not an
// application's own: an access violation, a stack overflow, an illegal instruction) and the breakpoints, in its own code (jvm.dll) or in the code
// that it generates (its code cache, its stubs: memory that is no module's), which it handles (implicit null checks, stack banging, SafeFetch)
// or reports as crashes. Not what a library raises and catches as a part of its work (an HRESULT that RPC raises, a C++ exception), nor a fault
// in another library's code, which that library may catch (one that it does not catch still goes to the JVM's unhandled exception filter).
bool jvmSees(EXCEPTION_POINTERS *exception) {
    DWORD code = exception->ExceptionRecord->ExceptionCode;
    if ((code & 0xE0000000u) != 0xC0000000u && code != EXCEPTION_BREAKPOINT && code != EXCEPTION_SINGLE_STEP) return false;
#if defined(_M_ARM64)
    uintptr_t pc = static_cast<uintptr_t>(exception->ContextRecord->Pc);
#else
    uintptr_t pc = static_cast<uintptr_t>(exception->ContextRecord->Rip);
#endif
    if (pc >= jvmStart && pc < jvmEnd) return true;
    // A module's code is an image; the JVM's generated code is not (VirtualQuery takes no lock, unlike the loader's functions).
    MEMORY_BASIC_INFORMATION memory;
    if (VirtualQuery(reinterpret_cast<LPCVOID>(pc), &memory, sizeof(memory)) == 0) return true;
    return memory.Type != MEM_IMAGE;
}

LONG CALLBACK filteredJvmHandler(EXCEPTION_POINTERS *exception) {
    if (jvmFilter != nullptr && jvmSees(exception)) return jvmFilter(exception);
    return EXCEPTION_CONTINUE_SEARCH;
}

LONG CALLBACK probeHandler(EXCEPTION_POINTERS *) { return EXCEPTION_CONTINUE_SEARCH; }
}  // namespace

// Works around a bug of the JVM on Windows ARM64 (JDK-8348862, backported to JDK 25: its vectored handler of exceptions reports every exception
// of an error's severity as a crash, in any thread, before the code that raised it can catch it): RPC raises an HRESULT that its caller catches
// whenever a call fails, which Chromium's threads do as a part of their work (a key of Windows Hello that is not there, at its start), and the
// JVM stopped KaSH for it. The JVM's handler is taken out of the vectored handlers and put back behind a filter that gives it only the faults of
// the processor and the system's errors in its own code and the code that it generates ([jvmSees]), the ones that it handled before that change;
// what is not caught still goes to its unhandled exception filter, which reports it. 1 when it is done, 0 when there was nothing to do (no such
// handler: another JVM, or not ARM64), -1 when it could not be done.
KASH_EXPORT int kash_filter_jvm_exceptions() {
#if defined(_M_ARM64)
    HMODULE jvm = GetModuleHandleW(L"jvm.dll");
    if (jvm == nullptr) return 0;
    // Exported as C++ (`JNIEXPORT LONG WINAPI topLevelExceptionFilter(struct _EXCEPTION_POINTERS*)`): by its decorated name.
    auto filter = reinterpret_cast<PVECTORED_EXCEPTION_HANDLER>(GetProcAddress(jvm, "?topLevelExceptionFilter@@YAJPEAU_EXCEPTION_POINTERS@@@Z"));
    if (filter == nullptr) filter = reinterpret_cast<PVECTORED_EXCEPTION_HANDLER>(GetProcAddress(jvm, "topLevelExceptionFilter"));
    if (filter == nullptr) return 0;
    // A vectored handler's handle is its entry in the system's list (a LIST_ENTRY first, then the handler, encoded with the process's cookie, at
    // an offset that depends on Windows' version): it is found from an entry of KaSH's own, whose handler is known.
    PVOID probe = AddVectoredExceptionHandler(0, probeHandler);
    if (probe == nullptr) return -1;
    auto fields = reinterpret_cast<PVOID *>(probe);
    int offset = -1;
    for (int i = 2; i < 8; i++) {
        if (DecodePointer(fields[i]) == reinterpret_cast<PVOID>(probeHandler)) {
            offset = i;
            break;
        }
    }
    PVOID found = nullptr;
    if (offset >= 0) {
        auto head = reinterpret_cast<LIST_ENTRY *>(probe);
        for (LIST_ENTRY *entry = head->Flink; entry != head && entry != nullptr; entry = entry->Flink) {
            if (DecodePointer(reinterpret_cast<PVOID *>(entry)[offset]) == reinterpret_cast<PVOID>(filter)) {
                found = entry;
                break;
            }
        }
    }
    RemoveVectoredExceptionHandler(probe);
    if (found == nullptr) return -1;
    MODULEINFO module{};
    if (!GetModuleInformation(GetCurrentProcess(), jvm, &module, sizeof(module))) return -1;
    jvmStart = reinterpret_cast<uintptr_t>(module.lpBaseOfDll);
    jvmEnd = jvmStart + module.SizeOfImage;
    jvmFilter = filter;
    // First, as the JVM's was: before any other handler.
    if (AddVectoredExceptionHandler(1, filteredJvmHandler) == nullptr) return -1;
    RemoveVectoredExceptionHandler(found);
    return 1;
#else
    return 0;
#endif
}
