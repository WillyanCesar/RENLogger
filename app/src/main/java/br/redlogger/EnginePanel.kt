package br.redlogger

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp

@Composable
internal fun EnginePanel(state:LoggerState, choose:(Int,Set<String>)->Unit) {
    var group by rememberSaveable { mutableStateOf("combustao") }
    var setup by rememberSaveable { mutableStateOf(false) }
    var chart by remember { mutableStateOf(setOf("222841","222842","222843","222449","22244A")) }
    val active=engineSelection(state.engineMode,state.engineCustom)
    Panel("Motor · EMS312X") {
        OutlinedButton({setup=!setup},enabled=!state.recording) {
            Text("Perfil · "+engineModes[state.engineMode])
        }
        if(setup && !state.recording) {
            engineModes.forEachIndexed { index,label ->
                TextButton({
                    choose(index,if(index==5 && state.engineCustom.isEmpty()) active else state.engineCustom)
                    setup=index==5
                }) { Text(label) }
            }
            if(state.engineMode==5) {
                engineCommands.forEach { (id,fields) ->
                    Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(id in active,{ selected->
                            val keys=if(selected) active+id else active-id
                            if(keys.isNotEmpty()) choose(5,keys)
                        })
                        Text("$id · ${fields.first().label}")
                    }
                }
                Button({setup=false}) { Text("Concluir seleção") }
            }
        }
        Text("${active.size} comandos selecionados · OBD conforme suporte da ECU",style=MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            mapOf("motor" to "Geral","sondas" to "Sondas","mistura" to "Mistura","combustao" to "Combustão",
                "detonacao" to "Detonação","combustivel" to "Combustível","eventos" to "Eventos","graficos" to "Gráficos")
                .forEach { (key,name)-> FilterChip(group==key,{group=key},{Text(name)}) }
        }
        if(group=="eventos") {
            if(state.engineEvents.isEmpty()) Text("Nenhuma mudança registrada.")
            state.engineEvents.asReversed().take(25).forEach { Text(it) }
        }
        if(group=="combustao" || group=="detonacao") Text("Novas = aumentos desde o início da gravação ou do monitoramento. O total da ECU é independente.",style=MaterialTheme.typography.bodySmall)
        if(group=="combustivel") {
            val a=state.engineData["22287B"]?.lastOrNull()?.value
            val b=state.engineData["0152"]?.lastOrNull()?.value
            if(a!=null && b!=null) Text("Renault − OBD · ${number(a-b)} p.p.")
        }
        if(group=="graficos") Text("Marque os canais nas abas para comparar as curvas. Escalas individuais.")
        val fields=engineFields.filter { if(group=="graficos") it.key in chart else it.group==group }
        fields.forEach { f ->
            val list=state.engineData[f.key].orEmpty()
            val last=list.lastOrNull()
            val n=last?.value
            val label=if(f.command !in active) "Fora do perfil" else if(n==null) last?.quality ?: "Sem leitura"
                else stateName(f.key,n.toInt()) ?: "${number(n)} ${f.unit}"
            HorizontalDivider()
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(f.label,style=MaterialTheme.typography.titleSmall)
                    Text("${f.key} · ${number(engineHz(list))} Hz · ${last?.latency ?: "—"} ms",style=MaterialTheme.typography.bodySmall)
                }
                Checkbox(f.key in chart,{ chart=if(it) chart+f.key else chart-f.key })
            }
            Text(label,color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.titleMedium)
            state.counters[f.key]?.let { c ->
                Text("Inicial ${c.first} · Novas ${if(c.count>1) c.increases else "—"} · Quedas ${c.resets}")
            }
            if(f.key in chart && list.size>1) EngineTrace(list)
        }
    }
}

@Composable
private fun EngineTrace(points:List<EnginePoint>) {
    val good=points.mapNotNull { it.value }
    val low=good.minOrNull() ?: return
    val high=good.maxOrNull() ?: return
    val color=MaterialTheme.colorScheme.primary
    Text("${number(low)} – ${number(high)}",style=MaterialTheme.typography.labelSmall)
    Canvas(Modifier.fillMaxWidth().height(54.dp)) {
        val span=(points.last().ms-points.first().ms).coerceAtLeast(1)
        var prev:Offset?=null
        for(p in points) {
            val next=p.value?.let { Offset((p.ms-points.first().ms)*size.width/span,
                if(high==low) size.height/2 else size.height*(1-((it-low)/(high-low)).toFloat())) }
            if(next!=null && prev!=null) drawLine(color,prev,next,2.dp.toPx())
            prev=next
        }
    }
}
