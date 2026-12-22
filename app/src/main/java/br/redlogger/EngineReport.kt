package br.redlogger

import java.io.File
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.*

internal fun validEngineHeader(h:List<String>):Boolean {
    val base="utc,elapsed_ms,source,pid,value,unit,quality,phase,event,raw".split(",")
    return h==base || h==base+"latency_ms"
}
internal fun engineHz(points:List<EnginePoint>):Double? {
    val good=points.filter { it.value!=null }
    return if(good.size<2 || good.last().ms<=good.first().ms) null
        else (good.size-1)*1000.0/(good.last().ms-good.first().ms)
}
internal fun number(v:Double?)=v?.let { "%.5f".format(Locale.ROOT,it).trimEnd('0').trimEnd('.') } ?: "—"
private fun esc(s:Any?)=s.toString().replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
private class Metric {
    var valid=0L
    var invalid=0L
    var low=Double.POSITIVE_INFINITY
    var high=Double.NEGATIVE_INFINITY
    var sum=0.0
    var first=0L
    var last=0L
    var latency=0L
    var timed=0L
    var transitions=0
    var above:Boolean?=null
    var track:CounterTrack?=null
    val mean get()=if(valid==0L) null else sum/valid
    val hz get()=if(last>first) (valid-1)*1000.0/(last-first) else null
    val averageLatency get()=if(timed>0) latency.toDouble()/timed else null
    fun add(p:EnginePoint,f:EngineField) {
        if(p.latency>=0) { latency+=p.latency; timed++ }
        val n=p.value
        if(n==null) { invalid++; above=null; return }
        if(valid++==0L) first=p.ms
        last=p.ms
        sum+=n
        low=minOf(low,n)
        high=maxOf(high,n)
        if(f.counter) track=track?.update(n.toInt()) ?: CounterTrack(n.toInt(),n.toInt())
        if(f.key in probeIds && (n<400 || n>500)) {
            if(above==false && n>500) transitions++
            above=n>500
        }
    }
}

private val contextKeys=probeIds+misfires+listOf("010C","22240B","010B","222001","0105","2228C5",
    "22287B","0152","222807","010E","0106","0107","222850","22284E")+knocks
private val contextLabels=listOf("pre_mV","pos_mV","falhas_C1","falhas_C2","falhas_C3","falhas_ECU","rpm",
    "map_mbar","map_obd_kPa","agua_C","agua_obd_C","lambda","etanol_pct","etanol_obd_pct","avanco_uds",
    "avanco_obd","stft","ltft","correcao","regulacao","det_C1","det_C2","det_C3")
private fun engineKey(row:List<String>):String {
    if(row[2].startsWith("DDT ")) return if(row[3].startsWith("EMS312X|")) row[3].split('|')[1] else ""
    return when(row[3]) {
        "14"->"222449"
        "15"->"22244A"
        else->"01"+row[3]
    }
}
private fun File.walkRows(block:(List<String>,EngineField,EnginePoint)->Unit) {
    bufferedReader().use { input ->
        readCsvRecord(input)
        while(true) {
            val r=readCsvRecord(input) ?: break
            val f=engineByKey[engineKey(r)] ?: continue
            var n=r[4].toDoubleOrNull()?.takeIf { it.isFinite() && r[6]=="ok" }
            if(f.key in probeIds && n!=null) n=oxygenMillivolts(n,r[5])
            block(r,f,EnginePoint(r[1].toLong(),n,r[6],r.getOrNull(10)?.toLongOrNull() ?: -1))
        }
    }
}

internal fun writeEngineReport(csv:File,out:ZipOutputStream,review:SessionReview,info:JsonObject,options:String) {
    val metrics=linkedMapOf<String,Metric>()
    val latest=mutableMapOf<String,EnginePoint>()
    var origin:Long?=null
    var totalEvents=0
    val visible=mutableListOf<String>()
    val traces=probeIds.associateWith { arrayOfNulls<Double>(600) }
    val eventBins=mutableSetOf<Pair<Int,Int>>()
    val heaterStart=mutableMapOf<String,Long>()
    val heaterChange=mutableMapOf<String,Long>()
    val ethanolRange=mutableListOf<Double>()
    fun open(name:String)=out.putNextEntry(ZipEntry(name).apply { time=0 })
    fun write(name:String,data:Any) {
        open(name); out.write(data.toString().toByteArray()); out.closeEntry()
    }
    fun row(values:List<Any?>)=values.joinToString(",") { csvField(it?.toString().orEmpty()) }+"\r\n"
    fun snapshot(t:Long)=contextKeys.flatMap { key ->
        val p=latest[key]
        val age=p?.let { t-it.ms }
        val maxAge=if(key in probeIds) 1000 else maxOf(3000,engineByKey.getValue(key).period*3)
        listOf(p?.value?.takeIf { age!=null && age in 0L..maxAge.toLong() },age)
    }
    fun counterValues()=misfires.map { k-> metrics[k]?.track?.takeIf { it.count>=2 }?.increases }
    val header=listOf("utc","sessao_ms","fase","comando","valor","unidade","qualidade","latencia_ms")+
        contextLabels.flatMap { listOf(it,it+"_idade_ms") }+listOf("novas_C1","novas_C2","novas_C3","novas_ECU")
    open("sondas_e_falhas.csv")
    val writer=out.bufferedWriter()
    writer.write(row(header))
    csv.walkRows { r,f,p ->
        val t=p.ms-(origin ?: p.ms.also { origin=it })
        val m=metrics.getOrPut(f.key){Metric()}
        if(f.key=="22287B" && p.value!=null) {
            if(ethanolRange.size<2) ethanolRange.add(p.value) else ethanolRange[1]=p.value
        }
        if(f.key in listOf("222506","222507") && p.value!=null) {
            if(p.value==0.0) heaterStart.putIfAbsent(f.key,t)
            else if(p.value in listOf(1.0,2.0) && f.key in heaterStart) heaterChange.putIfAbsent(f.key,t)
        }
        m.add(p,f)
        latest[f.key]=p
        if(f.key in probeIds || f.counter) {
            writer.write(row(listOf(r[0],t,r[7],f.key,p.value,f.unit,p.quality,p.latency.takeIf { it>=0 })+
                snapshot(p.ms)+counterValues()))
        }
        traces[f.key]?.set((t*599/review.durationMs.coerceAtLeast(1)).coerceIn(0,599).toInt(),p.value)
    }
    writer.flush(); out.closeEntry()
    latest.clear()
    val validCounters=mutableMapOf<String,EnginePoint>()
    open("eventos.json")
    writer.write("[")
    csv.walkRows { r,f,p ->
        latest[f.key]=p
        val previous=validCounters[f.key]
        if(p.value!=null && f.counter) validCounters[f.key]=p
        if(previous!=null && p.value!=null && previous.value!=p.value) {
            val delta=p.value.toInt()-checkNotNull(previous.value).toInt()
            val t=p.ms-(origin ?: p.ms)
            val from=t-(p.ms-previous.ms)
            if(delta>0 && f.key in misfires.take(3))
                eventBins.add((t*599/review.durationMs.coerceAtLeast(1)).coerceIn(0,599).toInt() to misfires.indexOf(f.key))
            val context=snapshot(p.ms)
            val event=buildJsonObject {
                put("utc",r[0]); put("inicio_ms",from); put("fim_ms",t); put("fase",r[7])
                put("comando",f.key); put("nome",f.label); put("anterior",previous.value); put("atual",p.value)
                put("incremento",delta.takeIf { it>0 }); put("queda",delta<0)
                context.forEachIndexed { i,v -> put(header[i+8],v as? Number) }
            }
            if(totalEvents++>0) writer.write(",")
            writer.write(event.toString())
            if(visible.size<300) {
                val cells=listOf("$from–$t",r[7],f.label,if(delta<0) "Queda" else "+$delta",
                    context[0],context[1],context[2],context[3],context[12],context[22],context[14],context[18],context[24],context[28])
                visible.add(cells.joinToString("","<tr>","</tr>") { "<td>${esc(it ?: "—")}</td>" })
            }
        }
    }
    writer.write("]");writer.flush();out.closeEntry()
    for(group in listOf("sondas","mistura","combustao","detonacao","combustivel","motor","comparativo_pids")) {
        open("$group.csv")
        writer.write(row(listOf("utc","sessao_ms","fase","comando","nome","valor","unidade","estado","qualidade","latencia_ms")))
        csv.walkRows { r,f,p ->
            if(f.group==group || (group=="comparativo_pids" && f.key in listOf("22287B","0152","222807","010E","222001","0105","22240B","010B"))) {
                writer.write(row(listOf(r[0],p.ms-(origin ?: p.ms),r[7],f.key,f.label,p.value,f.unit,
                    p.value?.let { stateName(f.key,it.toInt()) },p.quality,p.latency.takeIf { it>=0 })))
            }
        }
        writer.flush();out.closeEntry()
    }
    write("desempenho_elm.json",buildJsonObject {
        info["tempos"]?.let { put("requisicoes",it) }
        putJsonObject("canais") { metrics.forEach { (id,m)->putJsonObject(id) {
            put("validas",m.valid);put("invalidas",m.invalid);put("hz",m.hz);put("media_ms",m.averageLatency)
            put("media",m.mean);put("min",m.low.takeIf { it.isFinite() });put("max",m.high.takeIf { it.isFinite() })
        } } }
    })
    val html=buildString {
        append("""<!doctype html><html lang="pt-BR"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>RENLogger • Combustão</title>
<style>body{background:#10161e;color:#edf3f8;font:15px system-ui;margin:4% auto;padding:0 4%;max-width:1170px}h1,h2{letter-spacing:-.035em}h2{margin-top:36px}b,th{color:#54dfc5}p{color:#b5c4d3;line-height:1.6}section,svg{background:#192331;border-radius:12px;overflow:auto}table{white-space:nowrap;border-collapse:collapse;width:100%}td,th{padding:12px;text-align:right;border-bottom:1px solid #304051}td:first-child,th:first-child{text-align:left}svg{width:100%}@media print{body,section,svg{background:white;color:black}table{font-size:8px}td,th{padding:3px}p,b,th{color:black}}</style>""")
        append("<b>RENLOGGER / ANÁLISE DO MOTOR</b><h1>${esc(info["veiculo"]?.jsonPrimitive?.content ?: "Sessão")}</h1>")
        append("<p>${esc(java.time.Instant.ofEpochMilli(csv.lastModified()))} · ${review.durationMs/1000.0} s · ${review.count} amostras · ${esc(info["protocolo"] ?: "—")}</p>")
        fun table(head:String) { append("<section><table><tr>");head.split('|').forEach { append("<th>$it</th>") };append("</tr>") }
        fun endTable() { append("</table></section>") }
        append("<h2>Falhas e detonação por cilindro</h2>")
        table("Contador|Inicial|Último|Novas observadas|Quedas|Leituras válidas")
        for(k in misfires+knocks) {
            val c=metrics[k]?.track
            append("<tr><td>${engineByKey.getValue(k).label}</td><td>${c?.first ?: "—"}</td><td>${c?.last ?: "—"}</td><td>${c?.takeIf { it.count>1 }?.increases ?: "—"}</td><td>${c?.resets ?: "—"}</td><td>${c?.count ?: 0}</td></tr>")
        }
        endTable()
        append("<p>Novas = soma dos aumentos entre leituras válidas. Quedas podem indicar reinício ou estouro. O total da ECU é independente. Traços indicam dados insuficientes.</p>")
        append("<h2>Sondas e eventos</h2><p><b>Pré</b> · <span style='color:#ffb75a'>Pós</span> · escala de 0 a 1.200 mV · sessão completa, da esquerda para a direita</p>")
        append("<svg viewBox='0 0 600 175'>")
        for(i in 0..2) {
            val y=138+14*i
            append("<text x='2' y='$y' fill='#b5c4d3' font-size='10'>C${i+1}</text>")
            append("<path d='M20 ${y-3}H600' stroke='#475569'/>")
        }
        for((x,i) in eventBins) {
            val y=135+14*i
            append("<path d='M$x 5V$y' stroke='#fb7185' opacity='.3'/><circle cx='$x' cy='$y' r='3' fill='#fb7185'/>")
        }
        traces.forEach { (id,trace) ->
            val color=if(id==probeIds.first()) "#54dfc5" else "#ffb75a"
            var prev:Int?=null
            trace.forEachIndexed { i,v -> if(v!=null) {
                val y=125-v.coerceIn(0.0,1200.0)/10
                val j=prev
                if(j!=null && (i-j)*review.durationMs/599<1500) append("<line x1='$j' y1='${125-trace[j]!!.coerceIn(0.0,1200.0)/10}' x2='$i' y2='$y' stroke='$color'/>")
                else append("<circle cx='$i' cy='$y' r='1' fill='$color'/>")
                prev=i
            } }
        }
        append("</svg>")
        append("<p>Os pontos vermelhos mostram quando o contador de cada cilindro aumentou. O gráfico é amostrado. Consulte a tabela para ver a quantidade de falhas.</p>")
        append("<p>$totalEvents mudanças de contador. Cada intervalo indica quando a alteração foi detectada. A tabela usa as últimas leituras disponíveis até a detecção. Sondas com mais de 1 s são omitidas. Todos os registros estão em sondas_e_falhas.csv e eventos.json.</p>")
        table("Intervalo ms|Fase|Contador|Δ|Pré mV|Idade ms|Pós mV|Idade ms|RPM|λ|MAP mbar|°C|Etanol %|Avanço °")
        visible.forEach { append(it) };endTable()
        if(totalEvents>300) append("<p>Primeiros 300 eventos exibidos.</p>")
        append("<h2>Combustível e aquecimento</h2>")
        if(ethanolRange.size==2) append("<p>Etanol aprendido · ${number(ethanolRange.first())}% → ${number(ethanolRange.last())}% · variação ${number(ethanolRange.last()-ethanolRange.first())} p.p.</p>")
        else append("<p>Leituras insuficientes para calcular a variação de etanol.</p>")
        for((id,end) in heaterChange) append("<p>$id · ${end-heaterStart.getValue(id)} ms entre o primeiro estado frio e a ativação da estratégia. Não indica temperatura de operação.</p>")
        table("Comparação de médias|Renault|OBD-II|Diferença|Unidade")
        for((a,b) in listOf("22287B" to "0152","222001" to "0105","22240B" to "010B","222807" to "010E")) {
            val v=metrics[a]?.mean
            val w=metrics[b]?.mean?.times(if(b=="010B") 10.0 else 1.0)
            val delta=if(v!=null && w!=null) v-w else null
            val f=engineByKey.getValue(a)
            append("<tr><td>${f.label}</td><td>${number(v)}</td><td>${number(w)}</td><td>${number(delta)}</td><td>${f.unit}</td></tr>")
        }
        endTable()
        append("<h2>Estatísticas da sessão</h2>")
        table("Parâmetro|Comando|Unidade|Mín.|Média|Máx.|Válidas|Inválidas|Hz|Latência ms")
        metrics.forEach { (id,m) ->
            val f=engineByKey.getValue(id)
            append("<tr><td>${f.label}</td><td>$id</td><td>${f.unit}</td><td>${number(m.low.takeIf { it.isFinite() })}</td><td>${number(m.mean)}</td><td>${number(m.high.takeIf { it.isFinite() })}</td><td>${m.valid}</td><td>${m.invalid}</td><td>${number(m.hz)}</td><td>${number(m.averageLatency)}</td></tr>")
        }
        endTable()
        for(id in probeIds) metrics[id]?.let { m ->
            append("<p>${engineByKey.getValue(id).label} · ${m.transitions} subidas de menos de 400 para mais de 500 mV. Frequência observada · ${number(if(m.last>m.first) m.transitions*1000.0/(m.last-m.first) else null)} Hz</p>")
        }
        if('d' in options) append("<h2>Falhas registradas</h2><pre>${esc(info["falhas"]?.jsonPrimitive?.content ?: "Sem leitura")}</pre>")
        append("<p>O instante de uma falha individual e sua causa não podem ser determinados apenas pela mudança do contador.</p></html>")
    }
    write("resumo.html",html)
}
