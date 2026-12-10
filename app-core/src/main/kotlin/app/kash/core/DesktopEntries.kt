package app.kash.core

/**
 * What a desktop entry of Linux says of the application it launches (a `.desktop` file of an `applications` or `autostart` folder of XDG), of its
 * `[Desktop Entry]` group: its id (its file's name without `.desktop`), its `Name`, its `Exec`, and whether it is shown and started (`NoDisplay`,
 * `Hidden`, a `Type` that is not `Application`). As KaTTY reads them (`LinuxIdes.kt`): KaSH reads its own menu entry and its own autostart entry.
 */
public data class DesktopEntry(
    val id: String,
    val name: String?,
    val exec: String?,
    val shown: Boolean = true,
    /** `Hidden=true`: the entry is deleted for the user, which is how a desktop turns an autostart entry off. */
    val hidden: Boolean = false,
)

/**
 * The desktop entry of [text], the content of the file of [id], from its `[Desktop Entry]` group alone (an action, `[Desktop Action …]`, runs
 * something else), its values unescaped (`\s`, `\n`, `\t`, `\r`, `\\`); `null` when it has no such group. A localized key (`Name[fr]`) is not the key.
 */
public fun parseDesktopEntry(id: String, text: String): DesktopEntry? {
    var inEntry = false
    var found = false
    val values = HashMap<String, String>()
    for (raw in text.lineSequence()) {
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith('#')) continue
        if (line.startsWith('[')) {
            inEntry = line == "[Desktop Entry]"
            found = found || inEntry
            continue
        }
        if (!inEntry) continue
        val equals = line.indexOf('=').takeIf { it > 0 } ?: continue
        values.putIfAbsent(line.substring(0, equals).trim(), unescapeDesktopValue(line.substring(equals + 1).trim()))
    }
    if (!found) return null
    val hidden = values["Hidden"] == "true"
    val shown = values["NoDisplay"] != "true" && !hidden && (values["Type"] ?: "Application") == "Application"
    return DesktopEntry(id, values["Name"], values["Exec"], shown, hidden)
}

private fun unescapeDesktopValue(value: String): String = buildString {
    var i = 0
    while (i < value.length) {
        val c = value[i]
        if (c == '\\' && i + 1 < value.length) {
            when (val next = value[i + 1]) {
                's' -> append(' ')
                'n' -> append('\n')
                't' -> append('\t')
                'r' -> append('\r')
                '\\' -> append('\\')
                else -> append(c).append(next)
            }
            i += 2
        } else {
            append(c)
            i++
        }
    }
}

/**
 * The words of the command line of an `Exec` key, as the specification of desktop entries reads it: split at spaces, a word in double quotes kept
 * whole (`\"`, `` \` ``, `\$` and `\\` in it are the character), without its field codes (`%f`, `%U`…; `%%` is `%`). `null` for a line that cannot
 * be read (a quote that is not closed).
 */
public fun parseExec(exec: String): List<String>? =
    execWords(exec)?.filterNot { FIELD_CODE.matches(it) }?.map { it.replace("%%", "%") }

private fun execWords(exec: String): List<String>? {
    val words = ArrayList<String>()
    val word = StringBuilder()
    var inWord = false
    var quoted = false
    var i = 0
    while (i < exec.length) {
        val c = exec[i]
        when {
            quoted && c == '\\' && i + 1 < exec.length && exec[i + 1] in "\"`$\\" -> {
                word.append(exec[i + 1])
                i++
            }
            c == '"' -> {
                quoted = !quoted
                inWord = true
            }
            !quoted && c == ' ' -> {
                if (inWord) words += word.toString()
                word.clear()
                inWord = false
            }
            else -> {
                word.append(c)
                inWord = true
            }
        }
        i++
    }
    if (quoted) return null
    if (inWord) words += word.toString()
    return words
}

// A field code alone in its word: the files and addresses (`%f %F %u %U`), the icon, the name and the location (`%i %c %k`), and the deprecated ones.
private val FIELD_CODE = Regex("%[fFuUickdDnNvm]")

/**
 * A value of an `Exec` key that runs [argument] (a path): in double quotes, where `"`, `` ` ``, `$` and `\` take a backslash, and `%` is doubled
 * since it starts a field code; then written as a string of the file, whose backslashes are doubled again (the Desktop Entry Specification).
 */
public fun execArgument(argument: String): String {
    val quoted = buildString {
        append('"')
        for (c in argument) {
            when (c) {
                '"', '`', '$', '\\' -> append('\\').append(c)
                '%' -> append("%%")
                else -> append(c)
            }
        }
        append('"')
    }
    return desktopString(quoted)
}

/** A value of a desktop entry: a backslash, a line break, a tab and a carriage return are escaped. */
public fun desktopString(value: String): String = buildString {
    for (c in value) {
        when (c) {
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\t' -> append("\\t")
            '\r' -> append("\\r")
            else -> append(c)
        }
    }
}
