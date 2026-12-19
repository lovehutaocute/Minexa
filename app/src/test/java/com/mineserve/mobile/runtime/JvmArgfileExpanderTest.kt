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

    @Test
    fun fclLaunchSpecPutsJvmLibDirBeforeLibRoot() {
        val jreHome = tmp.newFolder("jre25")
        val libDir = File(jreHome, "lib").apply { mkdirs() }
        val serverDir = File(libDir, "server").apply { mkdirs() }
        File(serverDir, "libjvm.so").writeText("mock")
        File(libDir, "libjli.so").writeText("mock")
        val launcher = File(tmp.root, "liblaunch.so").apply { writeText("mock") }
        val srvDir = tmp.newFolder("mc-srv")
        val tmpDir = tmp.newFolder("mc-tmp")
        val extraLib = tmp.newFolder("native-lib")

        val spec = FclLaunchSpecBuilder.build(
            launcherBinary = launcher,
            jvmHome = jreHome,
            nativeLibDir = tmp.root.absolutePath,
            serverDir = srvDir,
            tmpDir = tmpDir,
            jvmArgs = listOf("-Xmx1024m", "-jar", "server.jar"),
            baseEnv = emptyMap(),
            timeZoneId = "Asia/Shanghai",
            extraLibraryDirs = listOf(extraLib)
        )

        val canonHome = jreHome.canonicalFile
        val expectedPrefix = "${File(canonHome, "lib/server").absolutePath}:${File(canonHome, "lib").absolutePath}"
        val ld = spec.env["LD_LIBRARY_PATH"].orEmpty()
        org.junit.Assert.assertTrue(
            "LD_LIBRARY_PATH must start with lib/server:lib to avoid libjli re-exec, got: $ld",
            ld == expectedPrefix || ld.startsWith("$expectedPrefix:")
        )
        assertEquals(canonHome.absolutePath, spec.env["JAVA_HOME"])
        assertEquals(File(canonHome, "lib/libjli.so").absolutePath, spec.env["EC_LIBJLI"])
        val canonTmp = tmpDir.canonicalFile.absolutePath
        org.junit.Assert.assertTrue(
            "LD_LIBRARY_PATH must include private tmpDir so SQLite/JNA .so can be dlopened, got: $ld",
            ":$ld:".contains(":$canonTmp:")
        )
        org.junit.Assert.assertTrue(spec.argv.contains("-Djava.io.tmpdir=$canonTmp"))
        org.junit.Assert.assertTrue(spec.argv.contains("-Djna.tmpdir=$canonTmp"))
        org.junit.Assert.assertTrue(spec.argv.contains("-Dorg.sqlite.tmpdir=$canonTmp"))
        assertEquals(canonTmp, spec.env["TMPDIR"])
    }
}
