package br.redlogger

import kotlinx.serialization.json.JsonObject

// EMS312X RDC 1.0 / 1.1. DDT scaling is (raw * step + offset) / divisor.
internal data class EngineField(val command:String, val label:String, val group:String, val unit:String,
    val period:Int, val bytes:Int=2, val step:Double=1.0, val offset:Double=0.0, val divisor:Double=1.0,
    val index:Int=-1) {
    val key = command + if(index<0) "" else ".0$index"
    val counter get() = command in misfires || command in knocks
    fun decode(reply:String):Double? {
        val prefix="62"+command.drop(2)
        val start=6+if(index<0) 0 else (4-index)*4
        if(!reply.startsWith(prefix) || reply.length < if(index<0) start+bytes*2 else 26) return null
        val raw=reply.substring(start,start+bytes*2).toIntOrNull(16) ?: return null
        val n=if(command in setOf("222506","222507")) raw and 3 else raw
        return (n*step+offset)/divisor
    }
}
internal val misfires=listOf("222841","222842","222843","222874")
internal val knocks=listOf("222847","222848","222849")
internal val probeIds=listOf("222449","22244A")
internal val engineFields = buildList {
    fun field(id:String,name:String,g:String,u:String,ms:Int,b:Int=2,s:Double=1.0,o:Double=0.0,d:Double=1.0,i:Int=-1) {
        add(EngineField("22"+id,name,g,u,ms,b,s,o,d,i))
    }
    field("2449","Sonda pré","sondas","mV",110)
    field("244A","Sonda pós","sondas","mV",110)
    field("244B","PWM aquecedor pré","sondas","%",2000,1,d=2.5499)
    field("244C","PWM aquecedor pós","sondas","%",2000,1,d=2.5499)
    field("2506","Progresso do aquecimento","sondas","",2000,1)
    field("2507","Indicador de aquecimento","sondas","",2000,1)
    field("28C5","Lambda","mistura","λ",350,s=0.00003051758)
    field("284E","Regulação de riqueza","mistura","",1000,1)
    field("2850","Correção da regulação","mistura","%",800,o=65535.167,d=98304.251)
    field("2851","Fator adaptativo","mistura","",2000,1,o=256.0,d=384.0)
    field("2852","Offset adaptativo","mistura","µs",2000,1,4.0,-512.0)
    field("2872","Correção do tempo de injeção","mistura","",3000,d=1000.0)
    field("2873","Média corrigida ALFACL","mistura","",3000,o=65535.167,d=98304.251)
    field("287C","Fases de aprendizado de álcool","combustivel","",5000,1)
    for(i in 0..4) {
        field("288D","Desvio mínimo .0$i","mistura","",5000,o=-32640.0,i=i)
        field("288E","Desvio máximo .0$i","mistura","",5000,o=-32640.0,i=i)
    }
    field("28C6","Solicitação de injeção","combustivel","µs",900,s=0.08192)
    field("2001","Arrefecimento Renault","motor","°C",2000,s=0.1,o=-273.0)
    field("240B","MAP Renault","motor","mbar",450)
    field("2807","Avanço Renault","detonacao","°",450,1,o=-63.0,d=2.666)
    misfires.forEachIndexed { i,k -> field(k.drop(2),if(i==3) "Falhas totais ECU" else "Falhas C${i+1}","combustao","",900) }
    knocks.forEachIndexed { i,k -> field(k.drop(2),"Detonação C${i+1}","detonacao","",1200) }
    field("284D","Ruído médio","detonacao","",1000,1)
    field("287B","Etanol aprendido","combustivel","%",5000,d=655.35)
    signals.filterNot { it.isOxygenVoltage() }.forEach {
        val g=when(it.pid){6,7->"mistura";14->"detonacao";82->"combustivel";else->"motor"}
        val ms=when(it.pid){12->300;11,14->600;82->5000;else->1200}
        add(EngineField("01"+hex(it.pid),it.name+" OBD",g,it.definition.unit,ms))
    }
}
internal val engineByKey=engineFields.associateBy { it.key }
internal val engineCommands=engineFields.groupBy { it.command }
internal val engineRequests=engineCommands.filterKeys { it.startsWith("22") }.mapValues { (id,fields) ->
    DdtRead(fields.first().label,id,("62"+id.drop(2)).chunked(2).map { it.toInt(16) },
        3+fields.sumOf { it.bytes },JsonObject(emptyMap()))
}
internal val engineModes=listOf("Completo","Sondas rápidas","Combustão","Mistura e combustível","Partida a frio","Personalizado")
internal fun engineSelection(mode:Int, custom:Set<String>)=engineCommands.filter { (id,fields) ->
    val group=fields.first().group
    val base=id in probeIds || id=="010C"
    when(mode) {
        1->base
        2->base || group in setOf("combustao","detonacao","motor") || id in listOf("2228C5","22287B")
        3->base || group in setOf("mistura","combustivel","sondas")
        4->base || group in setOf("motor","sondas","combustao") || id in listOf("2228C5","22287B","22284E")
        5->id in custom
        else->true
    }
}.keys

internal class EngineScheduler {
    private val last=mutableMapOf<String,Long>()
    private val retry=ElmReadBackoff<String>()
    private var latency=30.0
    fun next(now:Long, enabled:Set<String>):String? {
        if(origin==0L) origin=now
        // Slow links stretch requested periods while retaining a bounded share for the probes.
        val scale=maxOf(1.0,latency*enabled.sumOf { 1.0/engineCommands.getValue(it).first().period })
        return enabled.asSequence().filter { retry.isDue(it,now) }.map { key ->
            val period=engineCommands.getValue(key).first().period
            val interval=if(key in probeIds) maxOf(period.toDouble(),latency*4) else period*scale
            val elapsed=now-(last[key] ?: (origin-interval.toLong()-1))
            key to elapsed/interval
        }.filter { it.second>=1 }.maxByOrNull { it.second }?.first
    }
    private var origin=0L
    fun received(id:String,ok:Boolean,start:Long,end:Long) {
        retry.received(id,ok,end)
        last[id]=start
        latency=0.85*latency+0.15*(end-start+5).coerceIn(5,1500)
    }
}

internal data class EnginePoint(val ms:Long,val value:Double?,val quality:String,val latency:Long)
internal data class CounterTrack(val first:Int,val last:Int,val increases:Int=0,val resets:Int=0,val count:Int=1) {
    fun update(n:Int)=copy(last=n,increases=increases+maxOf(0,n-last),resets=resets+if(n<last) 1 else 0,count=count+1)
}
internal fun stateName(key:String,n:Int):String? = when(key) {
    "222506","222507" -> listOf("Sonda fria","Estratégia iniciada","Reinício").getOrNull(n)
    "22284E" -> mapOf(1 to "Partida",2 to "Malha aberta",4 to "Plena carga",8 to "Pré-malha fechada",16 to "Malha fechada",32 to "Modo OBD")[n]
    else -> null
}
