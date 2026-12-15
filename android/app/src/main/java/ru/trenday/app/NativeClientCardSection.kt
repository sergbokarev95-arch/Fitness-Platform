package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import org.json.JSONArray

private val goals=linkedMapOf("" to "Не указана","strength" to "Сила","fitness" to "Общая физическая форма","endurance" to "Выносливость","mobility" to "Подвижность","other" to "Другая")
private val experienceOptions=linkedMapOf("" to "Не указан","beginner" to "Начальный","some" to "Есть опыт","regular" to "Регулярные тренировки")
private val dayNames=listOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс")
private fun format(kind:String)=if(kind=="personal")"Персональная" else "Обычная"

@Composable
internal fun NativeClientCardSection(card:JSONObject,trainer:Boolean,enabled:Boolean,onSave:(JSONObject)->Unit,onFormat:(String)->Unit){
    val profile=card.optJSONObject("profile")?:return
    val revision=profile.optInt("revision")
    val kind=card.optString("trainingType")
    val storedDays=profile.optJSONArray("preferredDays")?.let{a->(0 until a.length()).map{a.getInt(it)}.toSet()}.orEmpty()
    var goal by remember(revision,card.optString("name")){mutableStateOf(profile.optString("goal"))}
    var experience by remember(revision,card.optString("name")){mutableStateOf(profile.optString("experience"))}
    var days by remember(revision,card.optString("name")){mutableStateOf(storedDays)}
    var formatConfirm by remember(kind){mutableStateOf(false)}
    Text("Карточка клиента",fontWeight=FontWeight.Bold)
    Text(card.optString("name"),fontWeight=FontWeight.SemiBold)
    Text("Формат: "+format(kind))
    if(trainer){
        CardChoice("Цель тренировок",goals,goal,enabled){goal=it}
        CardChoice("Опыт тренировок",experienceOptions,experience,enabled){experience=it}
        Text("Предпочтительные дни",fontWeight=FontWeight.Medium)
        dayNames.chunked(4).forEachIndexed{row,labels->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                labels.forEachIndexed{i,name->
                    val n=row*4+i+1
                    FilterChip(selected=n in days,onClick={days=if(n in days)days-n else days+n},label={Text(name)},enabled=enabled)
                }
            }
        }
        ShellButton("Сохранить анкету",{onSave(JSONObject().put("revision",revision).put("goal",goal).put("experience",experience).put("preferredDays",JSONArray(days.sorted())))},enabled=enabled,primary=true)
        ShellButton(if(kind=="personal")"Назначить обычный формат" else "Назначить персональный формат",{formatConfirm=true},enabled=enabled)
        if(formatConfirm)AlertDialog(onDismissRequest={formatConfirm=false},title={Text("Изменить формат?")},
            text={Text("Изменятся будущие заявки. Опубликованные занятия не изменятся.")},
            confirmButton={TextButton(onClick={formatConfirm=false;onFormat(if(kind=="personal")"regular" else "personal")}){Text("Подтвердить")}},
            dismissButton={TextButton(onClick={formatConfirm=false}){Text("Отмена")}})
    }else{
        Text("Цель: "+(goals[goal]?:"Не указана"))
        Text("Опыт: "+(experienceOptions[experience]?:"Не указан"))
        Text("Предпочтительные дни: "+storedDays.sorted().mapNotNull{dayNames.getOrNull(it-1)}.joinToString(", ").ifEmpty{"Не указаны"})
    }
    val history=card.optJSONArray("history")?.objects().orEmpty()
    var showHistory by remember{mutableStateOf(false)}
    ShellButton((if(showHistory)"Скрыть историю" else "История тренировок")+" · "+history.size,{showHistory=!showHistory})
    if(showHistory&&history.isEmpty())Text("Нет завершённых или отменённых занятий.",fontSize=13.sp)
    if(showHistory)history.forEach{s->
        Column(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Text(s.optString("date")+" · "+s.optString("start")+"–"+s.optString("end"),fontWeight=FontWeight.Medium)
            Text(format(s.optString("trainingType"))+" · "+(if(s.optBoolean("cancelled"))"Отменено" else attendanceLabel(s.optString("attendanceStatus")))+(if(s.optBoolean("charged"))" · Списано 1 занятие" else ""),fontSize=13.sp)
        }
    }
    if(showHistory&&card.optBoolean("hasOlderHistory"))Text("Показаны последние 100 занятий.",fontSize=12.sp)
}
@Composable
private fun CardChoice(title:String,options:Map<String,String>,value:String,enabled:Boolean,onChange:(String)->Unit){
    var expanded by remember{mutableStateOf(false)}
    Text(title,fontWeight=FontWeight.Medium)
    Box{
        ShellButton(options[value]?:"Не указано",{expanded=true},enabled=enabled)
        DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}){
            options.forEach{(key,label)->DropdownMenuItem(text={Text(label)},onClick={expanded=false;onChange(key)})}
        }
    }
}
