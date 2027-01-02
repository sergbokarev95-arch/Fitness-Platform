package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate

@Composable
internal fun NativeWeekArchiveButton(token:String,groupId:String,kind:String,selected:LocalDate,
    foreground:Boolean,enabled:Boolean,onAuthFailure:()->Unit,onSelect:(LocalDate)->Unit){
    // No disk cache or cross-account state. Leaving the view, losing access,
    // entering offline or editing a dirty request disposes the dialog.
    key(token,groupId,kind,selected,foreground,enabled){
        var opened by remember{mutableStateOf(false)}
        TrenNavigationRow("Архив недель",{opened=true},enabled=foreground&&enabled)
        if(opened&&foreground&&enabled)NativeWeekArchiveDialog(token,groupId,kind,selected,
            onClose={opened=false},onAuthFailure=onAuthFailure,onSelect={week->opened=false;onSelect(week)})
    }
}
@Composable
private fun NativeWeekArchiveDialog(token:String,groupId:String,kind:String,selected:LocalDate,
    onClose:()->Unit,onAuthFailure:()->Unit,onSelect:(LocalDate)->Unit){
    val scope=rememberCoroutineScope()
    var page by remember{mutableStateOf<JSONObject?>(null)}
    var cursor by remember{mutableStateOf<LocalDate?>(null)}
    var loading by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    suspend fun fetch(before:LocalDate?){
        if(loading)return
        loading=true;error=null
        try{
            val response=withContext(Dispatchers.IO){NativeApi.savedWeeks(token,groupId,kind,before)}
            page=response;cursor=before
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            page=null;error="Не удалось загрузить недели. Проверь соединение и повтори."
            if((e as? NativeFailure)?.status in listOf(401,403,404)||e is java.io.IOException)onAuthFailure()
        }finally{loading=false}
    }
    fun load(before:LocalDate?=null){scope.launch{fetch(before)}}
    LaunchedEffect(Unit){fetch(null)}
    val color=MaterialTheme.colorScheme
    TrenPopupDialog(onDismissRequest=onClose,shape=RoundedCornerShape(TrenDesignTokens.dialogRadius.dp),
        containerColor=color.surface,title={Text("Архив недель")},
        text={
            val exit=LocalTrenPopupExit.current
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let{Text(it,color=color.error,fontSize=TrenDesignTokens.typeCaption.sp);ShellButton("Повторить",{load()},enabled=!loading)}
                page?.let{data->
                    val weeks=data.getJSONArray("items").objects().map{LocalDate.parse(it.getString("week"))}
                    if(weeks.isEmpty())Text("Нет недель с сохранёнными данными.")
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max=400.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                        items(weeks){week->
                            TrenChoiceOption(TrenCalendarText.week(week),selected=week==selected,onClick={if(exit!=null)exit{onSelect(week)} else onSelect(week)},enabled=!loading)
                        }
                        if(!data.isNull("next"))item{ShellButton("Более ранние недели",{load(LocalDate.parse(data.getString("next")))},enabled=!loading)}
                        if(cursor!=null)item{ShellButton("К последним неделям",{load()},enabled=!loading)}
                    }
                }
            }
        },
        confirmButton={TrenTextButton(onClick=onClose){Text("Готово")}})
}
