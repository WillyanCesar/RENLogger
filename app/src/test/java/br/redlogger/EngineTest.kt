package br.redlogger

import java.io.File
import java.util.zip.ZipFile
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.Assertions.*
import kotlinx.serialization.json.*

class EngineTest {
    @Test fun matchBothEmsDefinitions() {
        val folder=System.getenv("RED_LOGGER_DDT_FIXTURES")
        org.junit.jupiter.api.Assumptions.assumeTrue(folder!=null)
        val files=File(folder!!).listFiles()!!.filter { it.name.startsWith("EMS312X") && it.extension=="json" }
        assertEquals(2,files.size)
        for(file in files) {
            val ecu=Json.parseToJsonElement(file.readText()).jsonObject
            val requests=ecu.getValue("requests").jsonArray.map { it.jsonObject }
            for((id,req) in engineRequests) {
                val def=requests.first { it["sentbytes"]?.jsonPrimitive?.content==id }
                val items=def.getValue("receivebyte_dataitems").jsonObject
                assertEquals(engineCommands.getValue(id).size,items.size)
                for((name,pos) in items) {
                    val spec=ecu.getValue("data").jsonObject.getValue(name).jsonObject
                    val field=engineByKey.getValue(if(items.size==1) id else id+"."+name.substringAfterLast('.'))
                    fun factor(k:String,default:Double)=spec[k]?.jsonPrimitive?.double ?: default
                    assertEquals(field.step,factor("step",1.0))
                    assertEquals(field.offset,factor("offset",0.0))
                    assertEquals(field.divisor,factor("divideby",1.0))
                    assertEquals(field.bytes,factor("bytescount",1.0).toInt())
                    assertEquals(if(field.index<0) 4 else 12-2*field.index,pos.jsonObject.getValue("firstbyte").jsonPrimitive.int)
                }
                assertEquals(id,req.requestHex)
            }
        }
    }
    @TempDir lateinit var dir:File

    @Test fun values() {
        assertEquals(29,engineRequests.size)
        assertEquals(850.0,engineByKey.getValue("222449").decode("6224490352"))
        assertEquals(100.0,engineByKey.getValue("22287B").decode("62287BFFFF"))
        assertEquals(1.0,engineByKey.getValue("2228C5").decode("6228C58000")!!,0.000001)
        assertNull(engineByKey.getValue("222841").decode("6228420004"))
        assertNull(engineByKey.getValue("222841").decode("62284100"))
        assertEquals(2.0,engineByKey.getValue("222506").decode("622506FE"))
        val packed="62288D7F807F817F827F837F84"
        assertEquals(listOf(4.0,3.0,2.0,1.0,0.0),engineCommands.getValue("22288D").map { it.decode(packed) })
        assertEquals(0.0,signals.first { it.pid==14 }.definition.decode(byteArrayOf(-128)))
    }
    @Test fun schedule() {
        for(cost in listOf(15L,80L,250L)) {
            val s=EngineScheduler()
            val counts=mutableMapOf<String,Int>()
            var now=100000L
            repeat(2000) {
                val id=s.next(now,engineCommands.keys)
                if(id!=null) {
                    counts[id]=(counts[id] ?: 0)+1
                    s.received(id,id!="222506",now,now+cost)
                    now+=cost
                }
                now+=5
            }
            assertEquals(engineCommands.keys,counts.keys)
            assertTrue(counts.getValue("222449")>counts.getValue("222841"))
        }
        assertEquals(setOf("010E"),engineSelection(5,setOf("010E")))
    }
    @Test fun counterDropIsNotAMisfire() {
        val track=CounterTrack(65534,65534).update(65535).update(0).update(2)
        assertEquals(3,track.increases)
        assertEquals(1,track.resets)
    }
    @Test fun recoveryKeepsOriginal() {
        val csv=File(dir,"antigo.csv")
        val zip=File(dir,"export.zip")
        val header="utc,elapsed_ms,source,pid,value,unit,quality,phase,event,raw\r\n"
        csv.writeText(header+"2026-12-22T12:34:56Z,100,OBD,14,0.8,V,ok,,,abc\r\n")
        File(csv.path+".json").writeText("{")
        val before=csv.readBytes()
        assertTrue(exportBundle(csv,zip,null))
        ZipFile(zip).use { assertTrue(it.getEntry("resumo.html")!=null) }
        assertTrue(before.contentEquals(csv.readBytes()))
        csv.appendText("incompleto")
        val broken=csv.readBytes()
        assertFalse(exportBundle(csv,zip,null))
        ZipFile(zip).use { z ->
            assertTrue(z.getInputStream(z.getEntry("dados.csv")).readBytes().contentEquals(broken))
        }
        assertTrue(broken.contentEquals(csv.readBytes()))
        assertTrue(receiverReason("busy")!=receiverReason("denied"))
    }
    @Test fun combinedTimeline() {
        val csv=File(dir,"session.csv")
        csv.writeText("utc,elapsed_ms,source,pid,value,unit,quality,phase,event,raw,latency_ms\n")
        fun append(ms:Int,pid:String,n:String) {
            val probe=pid.length==2
            val src=if(probe) "Renault DDT" else "DDT 7E0/7E8 EMS312X"
            val key=if(probe) pid else "EMS312X|$pid|Falhas"
            val unit=if(probe) "V" else ""
            csv.appendText("2026-12-22T12:34:56Z,$ms,$src,$key,$n,$unit,ok,<teste>,,PRIVADO,25\n")
        }
        append(500,"222841","10")
        append(540,"14","0.85")
        append(560,"15","0.72")
        append(700,"222841","13")
        append(2600,"222841","1")
        val review=csv.bufferedReader().use(::readSessionReview)
        assertEquals(3,review.engineCounters["222841"]?.increases)
        val zip=File(dir,"bundle.zip")
        createBundle(csv,zip,"",null)
        ZipFile(zip).use { z ->
            fun read(key:String)=z.getInputStream(z.getEntry(key)).bufferedReader().readText()
            val ev=Json.parseToJsonElement(read("eventos.json")).jsonArray
            assertEquals(2,ev.size)
            val first=ev.first().jsonObject
            assertEquals(3,first.getValue("incremento").jsonPrimitive.int)
            assertEquals(850.0,first.getValue("pre_mV").jsonPrimitive.double)
            assertEquals(720.0,first.getValue("pos_mV").jsonPrimitive.double)
            assertEquals(160,first.getValue("pre_mV_idade_ms").jsonPrimitive.int)
            assertEquals(JsonNull,ev.last().jsonObject["pre_mV"])
            assertEquals(JsonNull,ev.last().jsonObject["incremento"])
            assertFalse(read("resumo.html").contains("<teste>"))
            assertFalse(read("dados.csv").contains("PRIVADO"))
            assertTrue(read("sondas_e_falhas.csv").contains("850.0"))
        }
    }
}
