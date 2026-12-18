package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

internal fun draftReason(v:JSONObject):String = when(v.optString("detail",v.optString("reason"))){
    "full" -> "Все места на подходящее время заняты"
    "personal" -> "В это время уже стоит персональная тренировка"
    "window" -> "Время занято личным окном тренера"
    "occupied" -> "Подходящее время пересекается с другими занятиями или окном тренера"
    "unavailable" -> "Нет доступного времени по заявке"
    "manual" -> "Не назначено после ручной правки"
    else -> "Не вошло в найденный вариант"
}

@Composable
internal fun RowScope.DraftOption(label:String,chosen:Boolean,busy:Boolean,onClick:()->Unit){
    val scheme=MaterialTheme.colorScheme
    Surface(onClick=onClick,enabled=!busy,shape=RoundedCornerShape(TrenDesignTokens.buttonRadius.dp),
        color=if(chosen)scheme.primaryContainer else scheme.surfaceVariant,
        modifier=Modifier.weight(1f).heightIn(min=44.dp).semantics{selected=chosen}){
        Box(Modifier.padding(10.dp),contentAlignment=Alignment.Center){
            Text(label,color=if(chosen)scheme.onPrimaryContainer else scheme.onSurface,fontWeight=FontWeight.SemiBold,fontSize=14.sp)
        }
    }
}
