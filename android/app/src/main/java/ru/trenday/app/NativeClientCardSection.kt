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
import dev.appleuikit.glass.GlassCard
import androidx.compose.ui.text.style.TextAlign
import org.json.JSONArray

private val goals=linkedMapOf("" to "Не указана","strength" to "Сила","fitness" to "Общая физическая форма","endurance" to "Выносливость","mobility" to "Подвижность","other" to "Другая")
private val experienceOptions=linkedMapOf("" to "Не указан","beginner" to "Начальный","some" to "Есть опыт","regular" to "Регулярные тренировки")
private val dayNames=listOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс")
private fun format(kind:String)=if(kind=="personal")"Персональная" else "Обычная"

@Composable
internal fun NativeClientCardSection(page:CardPage,editing:Boolean,edit:()->Unit,card:JSONObject,trainer:Boolean,enabled:Boolean,history:List<JSONObject>,hasMore:Boolean,loadMore:()->Unit,onSave:(JSONObject)->Unit,onFormat:(String)->Unit){
    val profile=card.optJSONObject("profile")?:return
    val revision=profile.optInt("revision")
    val kind=card.optString("trainingType")
    val storedDays=profile.optJSONArray("preferredDays")?.let{a->(0 until a.length()).map{a.getInt(it)}.toSet()}.orEmpty()
    fun optionalText(key:String)=if(profile.isNull(key))"" else profile.optString(key)
    var fullName by remember(revision,card.optString("name")){mutableStateOf(optionalText("fullName"))}
    var age by remember(revision,card.optString("name")){mutableStateOf(optionalText("age"))}
    var height by remember(revision,card.optString("name")){mutableStateOf(optionalText("heightCm"))}
    var monthlyGoal by remember(revision,card.optString("name")){mutableStateOf(optionalText("monthlyGoal"))}
    var preferredStart by remember(revision,card.optString("name")){mutableStateOf(optionalText("preferredStart"))}
    var preferredEnd by remember(revision,card.optString("name")){mutableStateOf(optionalText("preferredEnd"))}
    val clock=Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]")
    val timesValid=(preferredStart.isEmpty()&&preferredEnd.isEmpty())||(clock.matches(preferredStart)&&clock.matches(preferredEnd)&&preferredStart<preferredEnd)
    var weight by remember(revision,card.optString("name")){mutableStateOf(optionalText("initialWeightKg"))}
    val weightNumber=weight.replace(',','.').toDoubleOrNull()
    val weightValid=weight.isBlank()||weightNumber?.let{it in 1.0..500.0}==true
    val initial=!trainer&&profile.has("clientSubmitted")&&!profile.optBoolean("clientSubmitted")
    var confirmInitial by remember{mutableStateOf(false)}
    val ageValid=age.isBlank()||age.toIntOrNull()?.let{it in 1..120}==true
    val heightValid=height.isBlank()||height.toIntOrNull()?.let{it in 30..250}==true
    var goal by remember(revision,card.optString("name")){mutableStateOf(profile.optString("goal"))}
    var experience by remember(revision,card.optString("name")){mutableStateOf(profile.optString("experience"))}
    var days by remember(revision,card.optString("name")){mutableStateOf(storedDays)}
    var formatConfirm by remember(kind){mutableStateOf(false)}
    if(page==CardPage.FORMAT){
        Text("Формат: "+format(kind))
        if(trainer)ShellButton(if(kind=="personal")"Назначить обычный формат" else "Назначить персональный формат",{formatConfirm=true},enabled=enabled)
        if(formatConfirm)TrenPopupDialog(onDismissRequest={formatConfirm=false},title={Text("Изменить формат?")},
            text={Text("Изменятся будущие заявки. Опубликованные занятия не изменятся.")},
            confirmButton={TrenTextButton(onClick={formatConfirm=false;onFormat(if(kind=="personal")"regular" else "personal")}){Text("Подтвердить")}},
            dismissButton={TrenTextButton(onClick={formatConfirm=false}){Text("Отмена")}})
    }else if(page==CardPage.PROFILE||page==CardPage.GOALS){
        val personal=page==CardPage.PROFILE
        if(editing&&(trainer||initial)){
            if(personal||initial){
                OutlinedTextField(fullName,{if(it.length<=120)fullName=it},label={Text("ФИО (необязательно)")},placeholder={Text(card.optString("name"))},enabled=enabled,singleLine=true,modifier=Modifier.fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                OutlinedTextField(age,{if(it.length<=3&&it.all{ch->ch in '0'..'9'})age=it},label={Text("Возраст, лет (необязательно)")},enabled=enabled,singleLine=true,isError=!ageValid,modifier=Modifier.fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                OutlinedTextField(height,{if(it.length<=3&&it.all{ch->ch in '0'..'9'})height=it},label={Text("Рост, см (необязательно)")},enabled=enabled,singleLine=true,isError=!heightValid,modifier=Modifier.fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                if(!ageValid||!heightValid)Text("Возраст: 1–120 лет, рост: 30–250 см.",color=MaterialTheme.colorScheme.error,fontSize=13.sp)
                OutlinedTextField(weight,{if(it.length<=8)weight=it},label={Text("Первоначальный вес, кг (необязательно)")},enabled=enabled,singleLine=true,isError=!weightValid,modifier=Modifier.fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                Text("История веса записывается в разделе замеров; медицинские данные здесь не вводятся.",fontSize=13.sp)
            }
            if(!personal||initial){
                CardChoice("Цель тренировок",goals,goal,enabled){goal=it}
                CardChoice("Опыт тренировок",experienceOptions,experience,enabled){experience=it}
                OutlinedTextField(monthlyGoal,{if(it.length<=240)monthlyGoal=it},label={Text("Цель на ближайший месяц (необязательно)")},enabled=enabled,singleLine=true,modifier=Modifier.fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                OutlinedTextField(preferredStart,{if(it.length<=5)preferredStart=it},label={Text("Предпочтительное время с (ЧЧ:ММ)")},enabled=enabled,singleLine=true,isError=!timesValid,modifier=Modifier.fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                OutlinedTextField(preferredEnd,{if(it.length<=5)preferredEnd=it},label={Text("Предпочтительное время до (ЧЧ:ММ)")},enabled=enabled,singleLine=true,isError=!timesValid,modifier=Modifier.fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                if(!timesValid)Text("Укажи оба времени, начало раньше конца, или оставь оба пустыми.",color=MaterialTheme.colorScheme.error,fontSize=13.sp)
                Text("Время по часовому поясу группы, справочно. Не заменяет недельную заявку.",fontSize=13.sp)
                Text("Предпочтительные дни",fontWeight=FontWeight.Medium)
                dayNames.chunked(4).forEachIndexed{row,labels->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                        labels.forEachIndexed{i,name->
                            val n=row*4+i+1
                            TrenGlassAction(onClick={days=if(n in days)days-n else days+n},modifier=Modifier.weight(1f),primary=n in days,enabled=enabled,contentPadding=PaddingValues(0.dp)){Text(name)}
                        }
                    }
                }
            }
            fun fields()=JSONObject().put("revision",revision).put("goal",goal).put("experience",experience).put("preferredDays",JSONArray(days.sorted())).put("fullName",fullName.trim()).put("age",age.toIntOrNull()?:JSONObject.NULL).put("heightCm",height.toIntOrNull()?:JSONObject.NULL).put("monthlyGoal",monthlyGoal.trim()).put("preferredStart",preferredStart).put("preferredEnd",preferredEnd).put("initialWeightKg",weightNumber?:JSONObject.NULL)
            ShellButton(if(initial)"Заполнить анкету один раз" else "Сохранить анкету",{if(initial)confirmInitial=true else onSave(fields())},enabled=enabled&&ageValid&&heightValid&&timesValid&&weightValid,primary=true)
            if(confirmInitial)TrenPopupDialog(onDismissRequest={confirmInitial=false},title={Text("Сохранить анкету?")},
                text={Text("После первого заполнения анкету ведёт тренер.")},
                confirmButton={TrenTextButton(onClick={confirmInitial=false;onSave(fields())}){Text("Сохранить")}},
                dismissButton={TrenTextButton(onClick={confirmInitial=false}){Text("Отмена")}})
        }else{
            if(personal){
                ProfileBlock("Личные данные",
                    (if(fullName.isBlank())"Имя аккаунта" else "ФИО") to fullName.ifBlank{card.optString("name")},
                    "Возраст" to age.takeIf{it.isNotBlank()}?.let{"$it лет"})
                ProfileBlock("Параметры",
                    "Рост" to height.takeIf{it.isNotBlank()}?.let{"$it см"},
                    "Начальный вес" to weight.takeIf{it.isNotBlank()}?.let{"$it кг"})
            }else{
                ProfileBlock("Тренировки",
                    "Цель" to goals[goal]?.takeIf{goal.isNotBlank()},
                    "Опыт" to experienceOptions[experience]?.takeIf{experience.isNotBlank()},
                    "Цель на месяц" to monthlyGoal)
                ProfileBlock("Удобное расписание",
                    "Дни недели" to storedDays.sorted().mapNotNull{dayNames.getOrNull(it-1)}.joinToString(", "),
                    "Время группы" to if(preferredStart.isBlank()||preferredEnd.isBlank())null else "$preferredStart–$preferredEnd")
            }
            if(trainer||initial)ShellButton(if(initial)"Заполнить анкету" else "Изменить",edit,enabled=enabled,primary=true)
        }
    }
    val showHistory=page==CardPage.TRAINING
    if(showHistory&&history.isEmpty())Text("Нет завершённых или отменённых занятий.",fontSize=13.sp)
    if(showHistory)history.forEach{s->
        Column(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Text(s.optString("date")+" · "+s.optString("start")+"–"+s.optString("end"),fontWeight=FontWeight.Medium)
            Text(format(s.optString("trainingType"))+" · "+(if(s.optBoolean("cancelled"))"Отменено" else attendanceLabel(s.optString("attendanceStatus")))+when{
                s.optBoolean("cancelled")||s.optString("trainingType")!="regular" -> ""
                s.optBoolean("charged") -> " · Списано 1 занятие"
                s.optBoolean("returned") -> " · Списание отменено"
                s.optString("attendanceStatus")=="unmarked" -> ""
                else -> " · Без списания"
            },fontSize=13.sp)
        }
    }
    if(showHistory&&hasMore)ShellButton("Показать более ранние тренировки",loadMore,enabled=enabled)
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


@Composable
private fun ProfileBlock(title:String,vararg rows:Pair<String,String?>){
    val scheme=MaterialTheme.colorScheme
    Text(title,Modifier.padding(start=6.dp,top=6.dp),fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=scheme.onSurfaceVariant)
    GlassCard(LocalTrenGlassTheme.current,contentPadding=PaddingValues(vertical=3.dp),spacing=0.dp){
        rows.forEachIndexed{index,(key,value)->
            if(index>0)dev.appleuikit.glass.GlassDivider(LocalTrenGlassTheme.current,Modifier.padding(start=16.dp))
            val line=Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=14.dp)
            if(value!=null&&value.length>20){
                Column(line,verticalArrangement=Arrangement.spacedBy(5.dp)){
                    Text(key,fontSize=14.sp,color=scheme.onSurfaceVariant)
                    Text(value,fontSize=16.sp)
                }
            }else Row(line,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                Text(key,Modifier.weight(1f),fontSize=16.sp)
                Text(value?.takeIf{it.isNotBlank()}?:"—",Modifier.weight(1f),textAlign=TextAlign.End,
                    color=scheme.onSurfaceVariant,fontSize=15.sp)
            }
        }
    }
}
