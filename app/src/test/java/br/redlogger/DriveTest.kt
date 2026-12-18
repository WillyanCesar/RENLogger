package br.redlogger

import java.io.File
import java.util.zip.ZipFile
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.Assertions.*

internal class DriveTest {
    @TempDir lateinit var dir: File

    private fun bundle(flags: String): File {
        val csv = File(dir,"sessao.csv")
        csv.writeText("utc,elapsed_ms,source,pid,value,unit,quality,phase,event,raw\r\n"+
            "2026-12-18T11:22:33.123Z,34,OBD,0C,900,rpm,ok,,,SECRET\r\n"+
            "2026-12-18T11:22:34.123Z,1034,OBD,0C,920,rpm,ok,,,SECRET\r\n")
        File(csv.path+".json").writeText("""{"falhas":"P0420","veiculo":"Sandero"}""")
        val zip = File(dir,"session.zip")
        createBundle(csv,zip,flags,"abc",mapOf("""["abc","UCH"]""" to """["motor"]""",
            """["other","UCH"]""" to """["other car"]"""))
        return zip
    }

    @Test fun minimal() {
        ZipFile(bundle("")).use { zip ->
            assertNull(zip.getEntry("dtcs.json"))
            assertNull(zip.getEntry("comunicacao.log"))
            assertNull(zip.getEntry("oficina.json"))
            val data = zip.getInputStream(zip.getEntry("dados.csv")).bufferedReader().readText()
            assertFalse(data.contains("SECRET"))
            assertEquals(2L,readSessionReview(data.reader().buffered()).count)
            assertTrue(zip.getInputStream(zip.getEntry("estatisticas.json")).bufferedReader().readText().contains("910"))
        }
    }
    @Test fun explicitExtras() {
        ZipFile(bundle("ord")).use { zip ->
            fun read(name:String) = zip.getInputStream(zip.getEntry(name)).bufferedReader().readText()
            assertTrue(read("dtcs.json").contains("P0420"))
            assertTrue(read("comunicacao.log").contains("SECRET"))
            assertTrue(read("oficina.json").contains("motor"))
            assertFalse(read("oficina.json").contains("other car"))
        }
    }
    @Test fun invitations() {
        val url = "https://script.google.com/macros/s/"+"a".repeat(48)+"/exec#"+"b".repeat(64)
        assertTrue(invitePattern.matches(url))
        assertFalse(invitePattern.matches(url.replace(".com",".com.example.org")))
        assertFalse(invitePattern.matches(url.substringBefore('#')))
    }
    @Test fun timing() {
        val t = RequestTiming()
        t.start()
        t.sample("010C",12,"ok")
        t.sample("010C",32,"timeout")
        t.sample("2EF190123456",12,"ok")
        val result = t.finish().toString()
        assertTrue(result.contains("22.0"))
        assertTrue(result.contains("\"timeouts\":1"))
        assertFalse(result.contains("123456"))
    }
    @Test fun checksum() {
        val f = File(dir,"test")
        f.writeText("abc")
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",f.sha256sum())
    }
}
