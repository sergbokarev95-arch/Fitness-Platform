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
internal fun NativeClientCardSection(page:CardPage,editing:Boolean,edit:()->Unit,card:JSONObject,trainer:Boolean,enabled:Boolean,onSave:(JSONObject)->Unit,onFormat:(String)->Unit){
    val profile=card.optJSONObject("profile")?:return
    val revision=profile.optInt("revision")
    val kind=card.optString("trainingType")
    val storedDays=profile.optJSONArray("preferredDays")?.let{a->(0 until a.length()).map{a.getInt(it)}.toSet()}.orEmpty()
    fun optionalText(key:String)=if(profile.isNull(key))"" else profile.optString(key)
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
        if(formatConfirm)DiaryDialog(onDismissRequest={formatConfirm=false},title={Text("Изменить формат?")},
            text={Text("Изменятся будущие заявки. Опубликованные занятия не изменятся.")},
            confirmButton={ShellButton("Подтвердить",{formatConfirm=false;onFormat(if(kind=="personal")"regular" else "personal")},primary=true)},
            dismissButton={ShellButton("Отмена",{formatConfirm=false})})
    }else if(page==CardPage.PROFILE||page==CardPage.GOALS){
        val personal=page==CardPage.PROFILE
        if(editing&&(trainer||initial)){
            if(personal||initial){
                Text(card.getString("name"),fontWeight=FontWeight.Medium)
                TrenFormField(age,{if(it.length<=3&&it.all{ch->ch in '0'..'9'})age=it},label={Text("Возраст, лет (необязательно)")},enabled=enabled,singleLine=true,isError=!ageValid,modifier=Modifier.fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                TrenFormField(height,{if(it.length<=3&&it.all{ch->ch in '0'..'9'})height=it},label={Text("Рост, см (необязательно)")},enabled=enabled,singleLine=true,isError=!heightValid,modifier=Modifier.fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                if(!ageValid||!heightValid)Text("Возраст: 1–120 лет, рост: 30–250 см.",color=MaterialTheme.colorScheme.error,fontSize=TrenDesignTokens.typeCaption.sp)
                TrenFormField(weight,{if(it.length<=8)weight=it},label={Text("Первоначальный вес, кг (необязательно)")},enabled=enabled,singleLine=true,isError=!weightValid,modifier=Modifier.fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                Text("История веса записывается в разделе замеров; медицинские данные здесь не вводятся.",fontSize=TrenDesignTokens.typeCaption.sp)
            }
            if(!personal||initial){
                CardChoice("Цель тренировок",goals,goal,enabled){goal=it}
                CardChoice("Опыт тренировок",experienceOptions,experience,enabled){experience=it}
                TrenFormField(monthlyGoal,{if(it.length<=240)monthlyGoal=it},label={Text("Цель на ближайший месяц (необязательно)")},enabled=enabled,singleLine=true,modifier=Modifier.fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                TrenFormField(preferredStart,{if(it.length<=5)preferredStart=it},label={Text("Предпочтительное время с (ЧЧ:ММ)")},enabled=enabled,singleLine=true,isError=!timesValid,modifier=Modifier.fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                TrenFormField(preferredEnd,{if(it.length<=5)preferredEnd=it},label={Text("Предпочтительное время до (ЧЧ:ММ)")},enabled=enabled,singleLine=true,isError=!timesValid,modifier=Modifier.fillMaxWidth(),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                if(!timesValid)Text("Укажи оба времени, начало раньше конца, или оставь оба пустыми.",color=MaterialTheme.colorScheme.error,fontSize=TrenDesignTokens.typeCaption.sp)
                Text("Время по часовому поясу группы, справочно. Не заменяет недельную заявку.",fontSize=TrenDesignTokens.typeCaption.sp)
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
            fun fields()=JSONObject().put("revision",revision).put("goal",goal).put("experience",experience).put("preferredDays",JSONArray(days.sorted())).put("fullName","").put("age",age.toIntOrNull()?:JSONObject.NULL).put("heightCm",height.toIntOrNull()?:JSONObject.NULL).put("monthlyGoal",monthlyGoal.trim()).put("preferredStart",preferredStart).put("preferredEnd",preferredEnd).put("initialWeightKg",weightNumber?:JSONObject.NULL)
            ShellButton(if(initial)"Заполнить анкету один раз" else "Сохранить анкету",{if(initial)confirmInitial=true else onSave(fields())},enabled=enabled&&ageValid&&heightValid&&timesValid&&weightValid,primary=true)
            if(confirmInitial)TrenPopupDialog(onDismissRequest={confirmInitial=false},title={Text("Сохранить анкету?")},
                text={Text("После первого заполнения анкету ведёт тренер.")},
                confirmButton={TrenTextButton(primary=true,onClick={confirmInitial=false;onSave(fields())}){Text("Сохранить")}},
                dismissButton={TrenTextButton(onClick={confirmInitial=false}){Text("Отмена")}})
        }else{
            if(personal){
                ProfileBlock("Личные данные",
                    "ФИО" to card.getString("name"),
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

}
@Composable
internal fun CardChoice(title:String,options:Map<String,String>,value:String,enabled:Boolean,emptyLabel:String="Не указано",onChange:(String)->Unit){
    var expanded by remember{mutableStateOf(false)}
    var anchor by remember{mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)}
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(TrenDesignTokens.formInnerGap.dp)){
        Text(title,fontSize=TrenDesignTokens.typeCaption.sp,color=LocalTrenGlassTheme.current.muted)
        CompositionLocalProvider(LocalTrenStandaloneAction provides true){
            TrenDisclosureButton(options[value]?:emptyLabel,expanded,{expanded=true},enabled=enabled,modifier=Modifier.trenMenuAnchor{anchor=it})
        }
    }
    if(expanded){
        val entries=options.entries.toList()
        var choice by remember(value){mutableIntStateOf(entries.indexOfFirst{it.key==value}.coerceAtLeast(0))}
        if(entries.size<=5)TrenAnchoredPopup(anchor,dev.appleuikit.glass.HybridPresentation.Select,{expanded=false}){exit->
            entries.forEachIndexed{index,(key,label)->
                if(index>0)dev.appleuikit.glass.GlassDivider(LocalTrenGlassTheme.current,Modifier.padding(horizontal=12.dp))
                TrenCompactMenuRow(label,{exit{expanded=false;onChange(key)}},selected=key==value)
            }
        }else DiaryDialog(onDismissRequest={expanded=false},title={Text(title)},
            text={
                ChoiceWheel(entries.map{it.value},choice){choice=it}
            },
            confirmButton={ShellButton("Готово",{expanded=false;onChange(entries[choice].key)},primary=true)},
            dismissButton={ShellButton("Отмена",{expanded=false})})
    }

}


@Composable
private fun ProfileBlock(title:String,vararg rows:Pair<String,String?>){
    val scheme=MaterialTheme.colorScheme
    Text(title,Modifier.padding(start=6.dp,top=6.dp),fontSize=TrenDesignTokens.typeBody.sp,fontWeight=FontWeight.Medium,color=scheme.onSurfaceVariant)
    GlassCard(LocalTrenGlassTheme.current,contentPadding=PaddingValues(vertical=3.dp),spacing=0.dp){
        rows.forEachIndexed{index,(key,value)->
            if(index>0)dev.appleuikit.glass.GlassDivider(LocalTrenGlassTheme.current,Modifier.padding(start=16.dp))
            val line=Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=14.dp)
            if(value!=null&&value.length>24){
                Column(line,verticalArrangement=Arrangement.spacedBy(5.dp)){
                    Text(key,fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                    Text(value,fontSize=TrenDesignTokens.typeBody.sp)
                }
            }else Row(line,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                Text(key,fontSize=TrenDesignTokens.typeBody.sp)
                Text(value?.takeIf{it.isNotBlank()}?:"—",Modifier.weight(1f),textAlign=TextAlign.End,
                    color=scheme.onSurfaceVariant,fontSize=TrenDesignTokens.typeBody.sp)
            }
        }
    }
}
