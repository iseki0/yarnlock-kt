package space.iseki.yarnlock

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class YarnLockParserJvmTest {
    private fun readResourceBytes(path: String): ByteArray {
        val stream = javaClass.getResourceAsStream(path)
        assertNotNull(stream, "Missing test resource: $path")
        return stream.readBytes()
    }

    @Test
    fun parsesBlogYarnLock() {
        val bytes = readResourceBytes("/yarnlocks/blog.yarn.lock")
        val result = parseYarnLock(bytes, "blog.yarn.lock")
        assertEquals(ParseResultType.SUCCESS, result.type)

        val entry = result.obj["@adobe/css-tools@^4.0.1"] as? YarnValue.ObjectValue
        assertNotNull(entry, "Expected key @adobe/css-tools@^4.0.1")
        val version = entry.value["version"] as? YarnValue.StringValue
        assertNotNull(version, "Expected version field")
        assertEquals("4.3.1", version.value)

        val json = Json.encodeToString(ParseResult.serializer(), result)
        assertTrue(json.isNotEmpty())
    }

    @Test
    fun parsesKotlinGradlePluginYarnLock() {
        val bytes = readResourceBytes("/yarnlocks/kotlin-gradle-plugin.yarn.lock")
        val result = parseYarnLock(bytes, "kotlin-gradle-plugin.yarn.lock")
        assertEquals(ParseResultType.SUCCESS, result.type)

        val entry = result.obj["@colors/colors@1.5.0"] as? YarnValue.ObjectValue
        assertNotNull(entry, "Expected key @colors/colors@1.5.0")
        val version = entry.value["version"] as? YarnValue.StringValue
        assertNotNull(version, "Expected version field")
        assertEquals("1.5.0", version.value)
    }

    @Test
    fun parsesEmptyYarnLockWithCommentsOnly() {
        val bytes = readResourceBytes("/yarnlocks/empty.yarn.lock")
        val result = parseYarnLock(bytes, "empty.yarn.lock")
        assertEquals(ParseResultType.SUCCESS, result.type)
        assertTrue(result.obj.isEmpty(), "Expected empty object for comments-only yarn.lock")
    }

    @Test
    fun parsesMergeConflictAsMergedObject() {
        val text = """
            |<<<<<<< HEAD
            |left@^1.0.0:
            |  version "1.0.0"
            |  resolved "https://example.com/left.tgz"
            |=======
            |right@^2.0.0:
            |  version "2.0.0"
            |>>>>>>> feature-branch
        """.trimMargin()
        val result = parseYarnLock(text.encodeToByteArray(), "conflict.yarn.lock")
        assertEquals(ParseResultType.MERGE, result.type)

        val left = result.obj["left@^1.0.0"] as? YarnValue.ObjectValue
        assertNotNull(left, "Expected key left@^1.0.0")
        val leftVersion = left.value["version"] as? YarnValue.StringValue
        val leftResolved = left.value["resolved"] as? YarnValue.StringValue
        assertNotNull(leftVersion, "Expected left version")
        assertNotNull(leftResolved, "Expected left resolved")
        assertEquals("1.0.0", leftVersion.value)
        assertEquals("https://example.com/left.tgz", leftResolved.value)

        val right = result.obj["right@^2.0.0"] as? YarnValue.ObjectValue
        assertNotNull(right, "Expected key right@^2.0.0")
        val rightVersion = right.value["version"] as? YarnValue.StringValue
        assertNotNull(rightVersion, "Expected right version")
        assertEquals("2.0.0", rightVersion.value)
    }
}
