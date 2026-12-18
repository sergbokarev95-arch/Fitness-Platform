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
    val members=marks.getJSONArray("editableMembers").let{a->(0 until a.length()).map{a.getString(it)}.toSet()}
    val old=marks.getJSONObject("statuses")
    var selected by remember(session.getString("id"),marks.getInt("revision")){mutableStateOf(members.associateWith{old.optString(it,"unmarked")})}
    val regular=session.optString("trainingType")=="regular"
    var charges by remember(session.getString("id"),marks.getInt("revision")){mutableStateOf(members.associateWith{marks.optJSONObject("charges")?.optBoolean(it)==true})}
    val scheme=MaterialTheme.colorScheme
    TrenPopupDialog(onDismissRequest=onDismiss,title={Text("Посещаемость")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(session.getString("date")+" · "+session.getString("start")+" — "+session.getString("end"),fontSize=13.sp,color=scheme.onSurfaceVariant)
            for(person in session.getJSONArray("members").objects()){
                val id=person.getString("id")
                if(focusId!=null&&id!=focusId)continue
                Text(person.getString("name"),fontWeight=FontWeight.SemiBold)
                if(id !in members)Text(attendanceLabel(old.optString(id))+" · участник больше не в группе",fontSize=12.sp)
                else {
                    for(status in listOf("unmarked","present","absent")){
                        Row(Modifier.fillMaxWidth()){
                            DraftOption(attendanceLabel(status),selected[id]==status,busy){if(selected[id]!=status){selected=selected+(id to status);charges=charges+(id to (regular&&status=="present"))}}
                        }
                    }
                    if(regular&&selected[id]!="unmarked")Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                        Checkbox(checked=charges[id]==true,onCheckedChange={charges=charges+(id to it)},enabled=!busy)
                        Text("Списать 1 оплаченное занятие",fontSize=13.sp)
                    }
                }
            }
            Text(if(regular)"Списание отдельно для каждого клиента. Без оплаченного остатка можно сохранить факт посещения без списания." else "Персональная оплата ведётся отдельно. Абонемент не расходуется.",fontSize=12.sp,color=scheme.onSurfaceVariant)
            error?.let{Text(it,color=scheme.error)}
        }
    },confirmButton={TrenTextButton(enabled=!busy&&members.isNotEmpty(),onClick={onSave(JSONObject(selected),JSONObject(charges))}){Text(if(busy)"Сохранение…" else "Сохранить")}},
    dismissButton={TrenTextButton(enabled=!busy,onClick=onDismiss){Text("Отмена")}})
}
