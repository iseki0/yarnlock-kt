package space.iseki.yarnlock

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private const val LOCKFILE_VERSION = 1
private val VERSION_REGEX = Regex("^yarn lockfile v(\\d+)$")
private val STRING_CHAR_SET_PATTERN = Regex("^[a-zA-Z/.-]")
/**
 * Outcome of parsing a Yarn lockfile.
 */
@Serializable
enum class ParseResultType {
    MERGE, SUCCESS, CONFLICT,
}

/**
 * Parsed result with a top-level object when successful or merged.
 */
@Serializable
data class ParseResult(
    val type: ParseResultType,
    val obj: Map<String, YarnValue>,
)

/**
 * Typed value node in a Yarn lockfile.
 */
@Serializable
sealed class YarnValue {
    @Serializable
    @SerialName("string")
    data class StringValue(val value: String) : YarnValue()

    @Serializable
    @SerialName("boolean")
    data class BooleanValue(val value: Boolean) : YarnValue()

    @Serializable
    @SerialName("number")
    data class NumberValue(val value: Long) : YarnValue()

    @Serializable
    @SerialName("object")
    data class ObjectValue(val value: Map<String, YarnValue>) : YarnValue()
}

/**
 * Raised when a lockfile cannot be parsed.
 */
class ParseException(
    message: String,
    val line: Int,
    val col: Int,
    val offset: Int,
    val fileLoc: String,
) : RuntimeException(message)

private enum class TokenType {
    BOOLEAN, STRING, IDENTIFIER, EOF, COLON, NEWLINE, COMMENT, INDENT, INVALID, NUMBER, COMMA,
}

private data class Token(
    val line: Int,
    val col: Int,
    val offset: Int,
    val type: TokenType,
    val value: Any? = null,
)

private val VALID_PROP_VALUE_TOKENS = setOf(TokenType.BOOLEAN, TokenType.STRING, TokenType.NUMBER)

private fun isValidPropValueToken(token: Token): Boolean = token.type in VALID_PROP_VALUE_TOKENS

private fun toYarnValue(token: Token): YarnValue {
    return when (token.type) {
        TokenType.BOOLEAN -> YarnValue.BooleanValue(token.value as Boolean)
        TokenType.NUMBER -> YarnValue.NumberValue((token.value as Number).toLong())
        TokenType.STRING -> YarnValue.StringValue(token.value as String)
        else -> throw IllegalArgumentException("Unsupported token type for value: ${token.type}")
    }
}

private fun stripBom(input: String): String =
    if (input.isNotEmpty() && input.elementAt(0) == '\uFEFF') input.substring(1) else input

private fun parseJsonString(raw: String): String? {
    if (raw.length < 2 || raw.first() != '"' || raw.last() != '"') return null
    val sb = StringBuilder(raw.length - 2)
    var i = 1
    while (i < raw.length - 1) {
        val ch = raw.elementAt(i)
        if (ch == '\\') {
            if (i + 1 >= raw.length - 1) return null
            when (val esc = raw.elementAt(i + 1)) {
                '"', '\\', '/' -> sb.append(esc)
                'b' -> sb.append('\b')
                'f' -> sb.append('\u000C')
                'n' -> sb.append('\n')
                'r' -> sb.append('\r')
                't' -> sb.append('\t')
                'u' -> {
                    if (i + 5 >= raw.length) return null
                    val hex = raw.substring(i + 2, i + 6)
                    val code = hex.toIntOrNull(16) ?: return null
                    sb.append(code.toChar())
                    i += 4
                }

                else -> return null
            }
            i += 2
        } else {
            sb.append(ch)
            i++
        }
    }
    return sb.toString()
}

private fun tokenise(inputText: String): List<Token> {
    var input = inputText
    val tokens = ArrayList<Token>()
    var lastNewline = false
    var line = 1
    var col = 0
    var offset = 0

    fun addToken(type: TokenType, value: Any? = null) {
        tokens.add(Token(line, col, offset, type, value))
    }

    while (input.isNotEmpty()) {
        var chop = 0

        when (input.elementAt(0)) {
            '\n', '\r' -> {
                chop++
                if (input.length > 1 && input.elementAt(0) == '\r' && input.elementAt(1) == '\n') {
                    chop++
                }
                line++
                col = 0
                addToken(TokenType.NEWLINE)
            }

            '#' -> {
                chop++
                var nextNewline = input.indexOf('\n', chop)
                if (nextNewline == -1) nextNewline = input.length
                val value = input.substring(chop, nextNewline)
                chop = nextNewline
                addToken(TokenType.COMMENT, value)
            }

            ' ' -> {
                if (lastNewline) {
                    var indentSize = 1
                    var i = 1
                    while (i < input.length && input.elementAt(i) == ' ') {
                        indentSize++
                        i++
                    }
                    if (indentSize % 2 != 0) {
                        throw IllegalArgumentException("Invalid number of spaces")
                    }
                    chop = indentSize
                    addToken(TokenType.INDENT, indentSize / 2)
                } else {
                    chop = 1
                }
            }

            '"' -> {
                var i = 1
                while (i < input.length) {
                    if (input.elementAt(i) == '"') {
                        val isEscaped =
                            i > 0 && input.elementAt(i - 1) == '\\' && (i < 2 || input.elementAt(i - 2) != '\\')
                        if (!isEscaped) {
                            i++
                            break
                        }
                    }
                    i++
                }
                val raw = input.substring(0, i)
                chop = i
                val parsed = parseJsonString(raw)
                if (parsed == null) {
                    addToken(TokenType.INVALID)
                } else {
                    addToken(TokenType.STRING, parsed)
                }
            }

            ':' -> {
                addToken(TokenType.COLON)
                chop = 1
            }

            ',' -> {
                addToken(TokenType.COMMA)
                chop = 1
            }

            else -> {
                if (input.elementAt(0).isDigit()) {
                    var i = 0
                    while (i < input.length && input.elementAt(i).isDigit()) {
                        i++
                    }
                    val value = input.substring(0, i)
                    chop = i
                    addToken(TokenType.NUMBER, value.toLong())
                } else if (input.startsWith("true")) {
                    addToken(TokenType.BOOLEAN, true)
                    chop = 4
                } else if (input.startsWith("false")) {
                    addToken(TokenType.BOOLEAN, false)
                    chop = 5
                } else {
                    if (STRING_CHAR_SET_PATTERN.containsMatchIn(input)) {
                        var i = 0
                        while (i < input.length) {
                            val c = input.elementAt(i)
                            if (c == ':' || c == ' ' || c == '\n' || c == '\r' || c == ',') break
                            i++
                        }
                        val name = input.substring(0, i)
                        chop = i
                        addToken(TokenType.STRING, name)
                    } else {
                        addToken(TokenType.INVALID)
                    }
                }
            }
        }

        if (chop == 0) {
            addToken(TokenType.INVALID)
            break
        }

        col += chop
        lastNewline =
            input.elementAt(0) == '\n' || (input.elementAt(0) == '\r' && input.length > 1 && input.elementAt(1) == '\n')
        input = input.drop(chop)
        offset += chop
    }

    addToken(TokenType.EOF)
    return tokens
}

private class Parser(input: String, private val fileLoc: String = "lockfile") {
    private val tokens = tokenise(input)
    private var index = 0
    private var token: Token = Token(1, 0, 0, TokenType.EOF)
    private val comments = ArrayList<String>()

    private fun onComment(token: Token) {
        val value = token.value as? String ?: return
        val comment = value.trim()
        val match = VERSION_REGEX.find(comment)
        if (match != null) {
            val version = match.groupValues[1].toIntOrNull() ?: 0
            if (version > LOCKFILE_VERSION) {
                throw IllegalStateException(
                    "Can't install from a lockfile of version $version as you're on an old yarn version that only " + "supports versions up to $LOCKFILE_VERSION.",
                )
            }
        }
        comments.add(comment)
    }

    fun next(): Token {
        if (index >= tokens.size) {
            throw IllegalStateException("No more tokens")
        }
        val value = tokens[index++]
        return if (value.type == TokenType.COMMENT) {
            onComment(value)
            next()
        } else {
            token = value
            value
        }
    }

    private fun unexpected(message: String = "Unexpected token"): Nothing {
        val fullMessage = "$message ${token.line}:${token.col} in $fileLoc"
        throw ParseException(fullMessage, token.line, token.col, token.offset, fileLoc)
    }

    fun parse(indent: Int = 0): MutableMap<String, YarnValue> {
        val obj = linkedMapOf<String, YarnValue>()

        while (true) {
            val propToken = token
            when (propToken.type) {
                TokenType.NEWLINE -> {
                    val nextToken = next()
                    if (indent == 0) {
                        continue
                    }
                    if (nextToken.type != TokenType.INDENT) {
                        break
                    }
                    val indentValue = nextToken.value as? Int ?: break
                    if (indentValue == indent) {
                        next()
                    } else {
                        break
                    }
                }

                TokenType.INDENT -> {
                    val indentValue = propToken.value as? Int ?: break
                    if (indentValue == indent) {
                        next()
                    } else {
                        break
                    }
                }

                TokenType.EOF -> break
                TokenType.STRING -> {
                    val key = propToken.value as? String ?: unexpected("Expected a key")
                    val keys = ArrayList<String>()
                    keys.add(key)
                    next()

                    while (token.type == TokenType.COMMA) {
                        next()
                        val keyToken = token
                        if (keyToken.type != TokenType.STRING) {
                            unexpected("Expected string")
                        }
                        val extraKey = keyToken.value as? String ?: unexpected("Expected a key")
                        keys.add(extraKey)
                        next()
                    }

                    val wasColon = token.type == TokenType.COLON
                    if (wasColon) {
                        next()
                    }

                    if (isValidPropValueToken(token)) {
                        val value = toYarnValue(token)
                        for (entryKey in keys) {
                            obj[entryKey] = value
                        }
                        next()
                    } else if (wasColon) {
                        val valObj = parse(indent + 1)
                        val value = YarnValue.ObjectValue(valObj)
                        for (entryKey in keys) {
                            obj[entryKey] = value
                        }
                        if (indent != 0 && token.type != TokenType.INDENT) {
                            break
                        }
                    } else {
                        unexpected("Invalid value type")
                    }
                }

                else -> unexpected("Unknown token: $propToken")
            }
        }
        return obj
    }
}

private const val MERGE_CONFLICT_ANCESTOR = "|||||||"
private const val MERGE_CONFLICT_END = ">>>>>>>"
private const val MERGE_CONFLICT_SEP = "======="
private const val MERGE_CONFLICT_START = "<<<<<<<"

private fun extractConflictVariants(str: String): Pair<String, String> {
    val variants = arrayOf(mutableListOf<String>(), mutableListOf<String>())
    val lines = str.split(Regex("\\r?\\n")).toMutableList()
    var skip = false

    while (lines.isNotEmpty()) {
        val line = lines.removeAt(0)
        if (line.startsWith(MERGE_CONFLICT_START)) {
            while (lines.isNotEmpty()) {
                val conflictLine = lines.removeAt(0)
                if (conflictLine == MERGE_CONFLICT_SEP) {
                    skip = false
                    break
                } else if (skip || conflictLine.startsWith(MERGE_CONFLICT_ANCESTOR)) {
                    skip = true
                    continue
                } else {
                    variants[0].add(conflictLine)
                }
            }

            while (lines.isNotEmpty()) {
                val conflictLine = lines.removeAt(0)
                if (conflictLine.startsWith(MERGE_CONFLICT_END)) {
                    break
                } else {
                    variants[1].add(conflictLine)
                }
            }
        } else {
            variants[0].add(line)
            variants[1].add(line)
        }
    }

    return variants[0].joinToString("\n") to variants[1].joinToString("\n")
}

private fun hasMergeConflicts(str: String): Boolean {
    return str.contains(MERGE_CONFLICT_START) && str.contains(MERGE_CONFLICT_SEP) && str.contains(MERGE_CONFLICT_END)
}

private fun parseLockfile(str: String, fileLoc: String): Map<String, YarnValue> {
    val parser = Parser(str, fileLoc)
    parser.next()
    return parser.parse()
}

private fun parseWithConflict(str: String, fileLoc: String): ParseResult {
    val variants = extractConflictVariants(str)
    return try {
        val first = parseLockfile(variants.first, fileLoc)
        val second = parseLockfile(variants.second, fileLoc)
        val merged = linkedMapOf<String, YarnValue>()
        merged.putAll(first)
        merged.putAll(second)
        ParseResult(ParseResultType.MERGE, merged)
    } catch (err: ParseException) {
        ParseResult(ParseResultType.CONFLICT, emptyMap())
    }
}

/**
 * Parse a Yarn v1 lockfile payload.
 *
 * Supports merge-conflict markers and returns a merged object when possible.
 */
fun parseYarnLock(bytes: ByteArray, fileLoc: String = "lockfile"): ParseResult {
    val text = stripBom(bytes.decodeToString())
    return if (hasMergeConflicts(text)) {
        parseWithConflict(text, fileLoc)
    } else {
        ParseResult(ParseResultType.SUCCESS, parseLockfile(text, fileLoc))
    }
}
