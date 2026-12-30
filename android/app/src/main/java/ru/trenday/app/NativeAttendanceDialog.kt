package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

internal fun attendanceLabel(value:String)=when(value){"present"->"Посетил";"absent"->"Не пришёл";else->"Не отмечено"}

@Composable
internal fun NativeAttendanceDialog(session:JSONObject,marks:JSONObject,busy:Boolean,error:String?,onDismiss:()->Unit,focusId:String?=null,onSave:(JSONObject,JSONObject)->Unit){
    val members=marks.getJSONArray("editableMembers").let{a->(0 until a.length()).map{a.getString(it)}.filter{focusId==null||it==focusId}.toSet()}
    val old=marks.getJSONObject("statuses")
    var selected by remember(session.getString("id"),marks.getInt("revision")){mutableStateOf(members.associateWith{old.optString(it,"unmarked")})}
    val regular=session.optString("trainingType")=="regular"
    var charges by remember(session.getString("id"),marks.getInt("revision")){mutableStateOf(members.associateWith{marks.optJSONObject("charges")?.optBoolean(it)==true})}
    val scheme=MaterialTheme.colorScheme
    DiaryDialog(onDismissRequest=onDismiss,title={Text("Посещаемость")},text={
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(TrenCalendarText.date(session.getString("date"))+" · "+session.getString("start")+" — "+session.getString("end"),fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
            for(person in session.getJSONArray("members").objects()){
                val id=person.getString("id")
                if(focusId!=null&&id!=focusId)continue
                Text(person.getString("name"),fontWeight=FontWeight.Medium)
                if(id !in members)Text(attendanceLabel(old.optString(id))+" · участник больше не в группе",fontSize=TrenDesignTokens.typeCaption.sp)
                else {
                    val choices=if(regular) listOf(
                        Triple("Пришёл · списать занятие","present",true),
                        Triple("Не пришёл · списать занятие","absent",true),
                        Triple("Не пришёл · без списания","absent",false),
                        Triple("Пришёл · без списания","present",false)
                    ) else listOf(Triple("Пришёл","present",false),Triple("Не пришёл","absent",false))
                    for((label,value,debit) in choices+Triple("Убрать отметку","unmarked",false)){
                        if(value=="unmarked"&&!old.has(id)&&selected[id]=="unmarked")continue
                        val active=selected[id]==value&&charges[id]==debit
                        ShellButton((if(active)"✓ " else "")+label,{
                            selected=selected+(id to value)
                            charges=charges+(id to debit)
                        },enabled=!busy,primary=active)
                    }
                    if(marks.optJSONObject("charges")?.optBoolean(id)==true&&charges[id]!=true)
                        Text("После сохранения занятие вернётся на баланс.",fontSize=TrenDesignTokens.typeCaption.sp)
                }
            }
            Text(if(regular)"Можно списать занятие сейчас или вернуться к нему позже. Оплата регистрируется отдельно в дневнике." else "Персональная оплата ведётся отдельно. Абонемент не расходуется.",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
            error?.let{Text(it,color=scheme.error)}
        }
    },confirmButton={ShellButton("Сохранить",{onSave(JSONObject(selected),JSONObject(charges))},enabled=!busy&&members.isNotEmpty(),primary=true)},
    dismissButton={ShellButton("Отмена",onDismiss,enabled=!busy)})
}
