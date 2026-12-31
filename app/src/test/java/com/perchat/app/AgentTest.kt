package com.perchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory

class AgentTest {
    private fun ws(): Workspace {
        val d = createTempDirectory("ws").toFile()
        return Workspace(File(d, "w"), File(d, "h"))
    }

    private fun refused(block: () -> Unit) = try { block(); false } catch (_: IllegalArgumentException) { true }

    @Test fun pathsCannotLeaveTheWorkspace() {
        val w = ws()
        assertTrue(refused { w.write("../x.txt", "a") })
        assertTrue(refused { w.write("a/../../x.txt", "a") })
        assertTrue(refused { w.delete("") })
        w.write("/etc/passwd", "mine")                       // becomes a file inside the workspace
        assertTrue(File(w.root, "etc/passwd").isFile)
    }

    @Test fun editNeedsOneExactMatchAndIsAllOrNothing() {
        val w = ws()
        w.write("a.py", "x = 1\ny = 1\nz = 3   \n")
        assertTrue(refused { w.edit("a.py", listOf("= 1" to "= 2")) })
        assertTrue(refused { w.edit("a.py", listOf("x = 1" to "x = 9", "nope" to "")) })
        assertEquals("x = 1\ny = 1\nz = 3   \n", w.text("a.py"))
        w.edit("a.py", listOf("x = 1\n" to "x = 5\n", "z = 3\n" to "z = 4\n"))
        assertEquals("x = 5\ny = 1\nz = 4\n", w.text("a.py"))
    }

    @Test fun undoBringsBackOverwrittenMovedAndDeletedThings() {
        val w = ws()
        w.write("p/a.txt", "one"); w.write("p/a.txt", "two")
        w.undo("p/a.txt"); assertEquals("one", w.text("p/a.txt"))
        w.delete("p"); w.undo("p"); assertEquals("one", w.text("p/a.txt"))
        w.move("p/a.txt", "b.txt"); w.undo("p/a.txt"); assertEquals("one", w.text("p/a.txt"))
        w.write("new.txt", "n"); w.undo("new.txt"); assertFalse(w.file("new.txt").exists())
    }

    @Test fun zipRoundTripAndHostileEntries() {
        val w = ws()
        w.write("site/index.html", "<p>hi</p>"); w.write("site/js/a.js", "let a")
        val out = ByteArrayOutputStream(); w.zip("site", out)
        val dir = w.importZip("", "copy.zip", ByteArrayInputStream(out.toByteArray()))
        assertEquals("let a\n".trim(), w.text("$dir/js/a.js"))
        val evil = ByteArrayOutputStream()
        ZipOutputStream(evil).use { it.putNextEntry(ZipEntry("../../evil.txt")); it.write(1); it.closeEntry() }
        w.importZip("", "evil.zip", ByteArrayInputStream(evil.toByteArray()))
        assertFalse(File(w.root.parentFile, "evil.txt").exists())
    }

    @Test fun fileTagsAreReadInOrderAndContentIsNotReadAsTags() {
        val reply = "Making it.\n[[FS: mkdir | p]]\n[[WRITE: p/a.js]]\n```js\nconst a = b[c[0]]; // [[IMAGE: square | no]]\n```\n[[/WRITE]]\n" +
            "[[EDIT: p/a.js]]\n[[FIND]]\nconst a\n[[REPLACE]]\nlet a\n[[/EDIT]]\n[[FS: check | p]]"
        val (ops, text) = FileOps.extract(reply)
        assertEquals(listOf("MKDIR", "WRITE", "EDIT", "CHECK"), ops.map { it.op })
        assertEquals("const a = b[c[0]]; // [[IMAGE: square | no]]\n", ops[1].content)
        assertEquals(listOf("const a\n" to "let a\n"), ops[2].edits)
        assertEquals("Making it.", text.trim())
        val r = ReplyParser.parse(reply)
        assertTrue(r.pics.isEmpty())
        assertEquals(4, r.files.size)
        assertEquals("Making it.", r.text)
    }

    @Test fun cutOffBlocksAreNotWritten() {
        val (ops, text) = FileOps.extract("Here.\n[[WRITE: a.py]]\nprint(1")
        assertEquals("BROKEN", ops.single().op)
        assertEquals("Here.", text.trim())
        assertEquals("a.py", FileOps.writing("x [[WRITE: a.py]]\nabc"))
        assertNull(FileOps.writing("x [[WRITE: a.py]]\nabc\n[[/WRITE]]"))
    }

    @Test fun websiteCopyButtonsAreDropped() {
        assertEquals("print(1)\n", FileOps.unfence("\npython\nCopy code\nprint(1)\n"))
    }

    @Test fun agentWritesThenReportsSyntax() {
        val w = ws()
        val agent = FileAgent(w, { path, text, done -> done(SyntaxCheck.local(SyntaxCheck.language(path), text)!!) }, { _, d -> d("") })
        var out: FileAgent.Done? = null
        agent.run(FileOp("WRITE", listOf("c.json"), "{\"a\": 1,}\n")) { out = it }
        assertTrue(out!!.result.contains("trailing comma"))
        agent.run(FileOp("READ", listOf("../secret"))) { out = it }
        assertTrue(out!!.result.startsWith("FAILED"))
        agent.run(FileOp("CHECK", listOf(""))) { out = it }
        assertTrue(out!!.result.contains("1 with problems"))
    }

    @Test fun jsonXmlHtmlCsv() {
        assertNull(SyntaxCheck.json("""{"a":[1,-2.5e3,true,null,"\u00e9\n"],"b":{}}"""))
        listOf("{'a':1}", "[1,]", "{\"a\" 1}", "01", "[1] x", "\"abc", "").forEach { assertNotNull(it, SyntaxCheck.json(it)) }
        assertEquals(3, SyntaxCheck.json("{\n\"a\": 1,\n}")!!.line)
        assertNull(SyntaxCheck.xml("<?xml version=\"1.0\"?><a><b x=\"1\"/></a>"))
        assertEquals(2, SyntaxCheck.xml("<a>\n<b></a>")!!.line)
        assertTrue(SyntaxCheck.html("<!doctype html><ul><li>a<li>b</ul><br><p>x<div title='>'>y</div><script>if(a<b){}</script> 1 < 2").isEmpty())
        assertFalse(SyntaxCheck.html("<div><span></div>").isEmpty())
        assertFalse(SyntaxCheck.html("<div>").isEmpty())
        assertEquals(listOf("javascript", "css"), SyntaxCheck.embedded("<script>a()</script>\n<style>a{}</style><script type=\"text/template\"><x></script>").map { it.first })
        assertTrue(SyntaxCheck.local("csv", "a,b\n\"1,\n2\",3\n")!!.ok)
        assertFalse(SyntaxCheck.local("csv", "a,b\n1\n")!!.ok)
    }

    @Test fun bracketsAreNotFooledByStringsAndComments() {
        assertNull(SyntaxCheck.brackets("kotlin", "fun f() { val s = \"}{ \${ if (a) \"(\" else \"\" }\" /* ( /* ) */ */ // ]\n val c = '{' }"))
        assertNotNull(SyntaxCheck.brackets("kotlin", "fun f() { g(1 }"))
        assertNotNull(SyntaxCheck.brackets("kotlin", "val s = \"abc\n"))
    }

    @Test fun thisAppsOwnKotlinPassesTheBracketCheck() {
        val dir = File("src/main/java/com/perchat/app").takeIf { it.isDirectory } ?: File("app/src/main/java/com/perchat/app")
        dir.listFiles()?.forEach { f ->
            val i = SyntaxCheck.brackets("kotlin", f.readText())
            assertNull("${f.name}:${i?.line} ${i?.msg}", i)
        }
    }

    @Test fun aCutOffFileIsFinishedNotRestarted() {
        val head = FileOps.keepLines("Here you go.\n[[WRITE: g.js]]\n```js\nconst first = 1;\nconst second = 2;\nconst thi")
        assertTrue(head.endsWith("const second = 2;\n"))
        val rest = "Sure, here is the rest:\n```js\nconst second = 2;\nconst third = 3;\n```\n[[/WRITE]]"
        val ops = FileOps.extract(FileOps.stitch(head, rest)).first
        assertEquals("WRITE", ops.single().op)
        assertEquals("const first = 1;\nconst second = 2;\nconst third = 3;\n", ops.single().content)
    }

    @Test fun aRestartedBlockReplacesTheCutOne() {
        val head = "[[WRITE: a.txt]]\nold start\n"
        val ops = FileOps.extract(FileOps.stitch(head, "[[WRITE: a.txt]]\nnew whole file\n[[/WRITE]]")).first
        assertEquals("new whole file\n", ops.single().content)
    }

    @Test fun aMissingClosingTagAfterACompleteCodeBlockIsAccepted() {
        assertEquals("WRITE", FileOps.extract("[[WRITE: a.js]]\n```js\nlet a = 1;\n```").first.single().op)
        assertEquals("BROKEN", FileOps.extract("[[WRITE: a.js]]\n```js\nlet a = 1;").first.single().op)
    }

    @Test fun aFileIsNotRewrittenForever() {
        val dir = java.nio.file.Files.createTempDirectory("loop").toFile()
        val agent = FileAgent(Workspace(java.io.File(dir, "w"), java.io.File(dir, "h")), { p, _, done -> done(Report("javascript", "test", emptyList())) }, { _, done -> done("") })
        fun write(c: String): String { var out = ""; agent.run(FileOp("WRITE", listOf("a.js"), c)) { out = it.result }; return out }
        assertTrue(write("1\n").startsWith("Created"))
        assertTrue(write("2\n").startsWith("Saved"))
        assertTrue(write("3\n").startsWith("NOT WRITTEN"))
        assertTrue(write("2\n").startsWith("NOTHING CHANGED"))
        assertEquals(2, agent.refusals)
        agent.newRequest()
        assertTrue(write("3\n").startsWith("Saved"))
    }

    @Test fun aFileCanBeWatchedWhileItIsWritten() {
        val c = FileOps.live("Sure.\n[[WRITE: g.html]]\n```html\n<h1>Hi</h1>\n<p>half") { null }.single()
        assertEquals("g.html", c.path)
        assertEquals("<h1>Hi</h1>\n<p>half", c.body)
        assertTrue(c.live)
        val e = FileOps.live("[[EDIT: a.js]]\n[[FIND]]\n```\nlet b = 2;\n```\n[[REPLACE]]\n```\nlet b = 3") { "let a = 1;\nlet b = 2;\n" }.single().edits.single()
        assertEquals(2, e.line)
        assertEquals("let b = 3", e.new)
        assertTrue(FileOps.live("I will use [[WRITE") { null }.isEmpty())
    }

    @Test fun playRequestsAreTools() {
        assertEquals("PLAY" to "type | #1 | hello", ReplyParser.parse("Ok. [[PLAY: type | #1 | hello]]").tools.single())
    }

    @Test fun aPlanIsReadAndTicked() {
        val steps = Plan.parse("1. Make folder | - Write page\nTest it")
        assertEquals(listOf("Make folder", "Write page", "Test it"), steps.map { it.text })
        Plan.mark(steps, "1, 3")
        assertEquals(listOf(true, false, true), steps.map { it.done })
        assertEquals("PLAN", ReplyParser.parse("Ok [[PLAN: a | b | c]]").actions.single().first)
    }

    @Test fun diffShowsOnlyWhatChanged() {
        val d = Diff.lines("a\nb\nc\n", "a\nB\nc\nd\n")
        assertEquals(" a-b+B c+d", d.joinToString("") { "${it.mark}${it.text}" })
        assertEquals("@", Diff.hunks(d, 0).first().mark.toString())
    }

    @Test fun oldVersionsCanBeBroughtBack() {
        val dir = java.nio.file.Files.createTempDirectory("ver").toFile()
        val ws = Workspace(java.io.File(dir, "w"), java.io.File(dir, "h"))
        ws.write("a.txt", "one\n"); ws.write("a.txt", "two\n"); ws.write("a.txt", "two\n"); ws.write("a.txt", "three\n")
        assertEquals(listOf("two\n", "one\n"), ws.versions("a.txt").map { it.text })
        ws.restore("a.txt", ws.versions("a.txt").last().id)
        assertEquals("one\n", ws.text("a.txt"))
        assertEquals("three\n", ws.versions("a.txt").first().text)
    }

    @Test fun codeInTheChatIsJoinedInsideItsBlock() {
        val head = FileOps.keepLines("Here:\n```html\n<div>one</div>\n<div>two</div>\n<di")
        assertEquals("Here:\n```html\n<div>one</div>\n<div>two</div>\n", head)
        val whole = FileOps.stitch(head, "```html\n<div>two</div>\n<div>three</div>\n```\nDone.")
        assertEquals("Here:\n```html\n<div>one</div>\n<div>two</div>\n<div>three</div>\n```\nDone.", whole)
        // a bare fence is the end of the code, not a new block
        assertEquals("```js\nlet a = 1;\n```", FileOps.stitch("```js\nlet a = 1;\n", "```"))
        assertEquals("Plain text that sto" + "pped.", FileOps.stitch("Plain text that sto", "pped."))
    }
}
