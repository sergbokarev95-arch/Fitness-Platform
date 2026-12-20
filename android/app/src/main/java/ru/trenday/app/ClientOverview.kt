package ru.trenday.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.appleuikit.glass.GlassCard
import org.json.JSONObject
import kotlin.math.abs

internal enum class CardPage(val title:String,val icon:Int=0){
    HOME("Карточка клиента"),PROFILE("Анкета клиента",R.drawable.ic_card_profile),
    GOALS("Цели и предпочтения",R.drawable.ic_card_goals),HEALTH("Медицинская анкета",R.drawable.ic_card_health),
    FORMAT("Формат тренировок",R.drawable.ic_card_format),PROGRAM("Программа тренировок",R.drawable.ic_card_program),
    TRAINING("История тренировок",R.drawable.ic_card_training),ATTENDANCE("Посещаемость",R.drawable.ic_card_attendance),
    PROGRESS("Прогресс и замеры",R.drawable.ic_card_progress),BALANCE("Оплаты и баланс",R.drawable.ic_card_balance),
    RECEIPTS("История оплат",R.drawable.ic_card_receipts),CHARGES("История списаний",R.drawable.ic_card_charges),
    PERSONAL("Персональные тренировки",R.drawable.ic_card_personal),PAY("Зарегистрировать оплату")
}

@Composable
internal fun Modifier.cardBack(enabled:Boolean,onBack:()->Unit):Modifier {
    val back by rememberUpdatedState(onBack)
    if(!enabled)return this
    return pointerInput(Unit){
        awaitEachGesture{
            val down=awaitFirstDown(requireUnconsumed=false)
            if(down.position.x>28.dp.toPx())return@awaitEachGesture
            while(true){
                val event=awaitPointerEvent()
                val change=event.changes.singleOrNull()?:break
                val delta=change.position-down.position
                if(change.isConsumed||abs(delta.y)>32.dp.toPx()||delta.x< -8.dp.toPx())break
                if(!change.pressed){
                    if(delta.x>72.dp.toPx()){change.consume();back()}
                    break
                }
            }
        }
    }
}

@Composable
internal fun ClientOverview(data:JSONObject,enabled:Boolean,count:String,paid:String,go:(CardPage)->Unit){
    val card=data.optJSONObject("card")
    val name=card?.optString("name").orEmpty()
    val scheme=MaterialTheme.colorScheme
    val theme=LocalTrenGlassTheme.current
    val personal=card?.optString("trainingType")=="personal"
    val kind=if(personal)"Персональный" else "Обычный"
    val tariff=when(data.optJSONObject("tariff")?.optString("mode")){
        "monthly"->"Абонемент"
        "per_session"->"Разовая оплата"
        else->""
    }
    Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(5.dp)){
        val initials=name.trim().split(Regex("\\s+")).take(2).joinToString(""){it.take(1)}.uppercase()
        Box(Modifier.size(64.dp).background(scheme.primary.copy(alpha=.15f),CircleShape),contentAlignment=Alignment.Center){
            Text(initials,fontSize=24.sp,fontWeight=FontWeight.Bold,color=scheme.primary)
        }
        Text(name,fontSize=22.sp,fontWeight=FontWeight.Bold,textAlign=TextAlign.Center)
        Text(listOf(kind+" формат",if(personal)"" else tariff).filter{it.isNotBlank()}.joinToString(" · "),fontSize=14.sp,color=scheme.onSurfaceVariant)
    }
    GlassCard(theme,contentPadding=PaddingValues(vertical=14.dp,horizontal=4.dp)){
        Row(Modifier.fillMaxWidth()){
            for((key,label) in listOf("presentCount" to "Посещено","absentCount" to "Пропущено","remainingUnits" to "Осталось")){
                if(key!="presentCount")VerticalDivider(Modifier.height(32.dp).align(Alignment.CenterVertically),thickness=.5.dp,color=theme.separator)
                Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally){
                    Text(if(data.isNull(key))"—" else data.optLong(key).toString(),fontWeight=FontWeight.Bold,fontSize=21.sp,
                        color=if(key=="remainingUnits")scheme.primary else scheme.onSurface)
                    Text(label,fontSize=12.sp,color=scheme.onSurfaceVariant,textAlign=TextAlign.Center)
                }
            }
        }
    }
    @Composable fun section(title:String,pages:List<CardPage>){
        Text(title,Modifier.padding(top=6.dp,start=6.dp),fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=scheme.onSurfaceVariant)
        GlassCard(theme,contentPadding=PaddingValues(vertical=4.dp),spacing=0.dp){
            for((index,page) in pages.withIndex()){
                if(index>0)dev.appleuikit.glass.GlassDivider(theme,Modifier.padding(start=45.dp))
                Row(Modifier.fillMaxWidth().clickable(enabled=enabled){go(page)}.heightIn(min=50.dp).padding(horizontal=14.dp,vertical=10.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    Icon(painterResource(page.icon),null,tint=scheme.primary,modifier=Modifier.size(21.dp))
                    Text(page.title,Modifier.weight(1f),fontSize=15.sp)
                    val value=when(page){CardPage.FORMAT->kind;CardPage.TRAINING->count;CardPage.BALANCE->paid;else->""}
                    if(value.isNotEmpty())Text(value,Modifier.widthIn(max=112.dp),fontSize=13.sp,color=scheme.onSurfaceVariant)
                    Icon(painterResource(R.drawable.ic_chevron_right),null,Modifier.size(16.dp),tint=scheme.onSurfaceVariant)
                }
            }
        }
    }
    section("Личные данные",listOf(CardPage.PROFILE,CardPage.GOALS,CardPage.HEALTH))
    section("Тренировки",listOf(CardPage.FORMAT,CardPage.PROGRAM,CardPage.TRAINING,CardPage.ATTENDANCE,CardPage.PROGRESS))
    val individual=data.optJSONObject("personal")
    section("Финансы",buildList{
        add(CardPage.BALANCE);add(CardPage.RECEIPTS);add(CardPage.CHARGES)
        if(individual!=null&&(personal||(individual.optJSONArray("sessions")?.length()?:0)>0||
            (individual.optJSONArray("events")?.length()?:0)>0||individual.optLong("paidMinor")>0))add(CardPage.PERSONAL)
    })
}
