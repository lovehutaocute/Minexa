package com.mineserve.mobile.runtime

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class JvmArgfileExpanderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun expandsCommentsQuotesAndNestedArgfiles() {
        val work = tmp.newFolder("srv")
        val nested = File(work, "user_jvm_args.txt")
        nested.writeText(
            """
            # comment ignored
            -Xmx2048m -XX:+UseG1GC
            "-Dfoo.path=/tmp/my dir/test"
            """.trimIndent()
        )
        val unixArgs = File(work, "libraries/unix_args.txt").apply {
            parentFile?.mkdirs()
            writeText(
                """
                # Forge args
                @user_jvm_args.txt
                -cp "libraries/a.jar:libraries/b.jar"
                net.minecraftforge.bootstrap.ForgeServer
                """.trimIndent()
            )
        }

        val expanded = JvmArgfileExpander.expand(
            listOf("-Dkeep=1", "@${unixArgs.relativeTo(work).path}", "nogui"),
            work
        )

        assertEquals(
            listOf(
                "-Dkeep=1",
                "-Xmx2048m",
                "-XX:+UseG1GC",
                "-Dfoo.path=/tmp/my dir/test",
                "-cp",
                "libraries/a.jar:libraries/b.jar",
                "net.minecraftforge.bootstrap.ForgeServer",
                "nogui"
            ),
            expanded
        )
    }

    @Test
    fun guardsAgainstRecursiveArgfileCycles() {
        val work = tmp.newFolder("cycle")
        val a = File(work, "a.txt")
        val b = File(work, "b.txt")
        a.writeText("-Da=1\n@b.txt")
        b.writeText("-Db=2\n@a.txt")

        val expanded = JvmArgfileExpander.expand(listOf("@a.txt"), work)
        assertEquals(listOf("-Da=1", "-Db=2"), expanded)
    }

    @Test
    fun supportsBackslashLineContinuationAndEscapedQuotes() {
        val work = tmp.newFolder("escape")
        val cfg = File(work, "args.txt")
        cfg.writeText(
            """
            -Dfirst=1 \
              -Dsecond=2
            "-Dmsg=\"hello world\""
            """.trimIndent()
        )
        val expanded = JvmArgfileExpander.expand(listOf("@args.txt"), work)
        assertEquals(listOf("-Dfirst=1", "-Dsecond=2", "-Dmsg=\"hello world\""), expanded)
    }
}
