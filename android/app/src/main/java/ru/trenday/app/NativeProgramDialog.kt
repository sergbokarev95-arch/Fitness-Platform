package ru.trenday.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.saveable.rememberSaveable
import org.json.JSONObject
import org.json.JSONArray
import java.time.LocalDate

private data class ProgramRow(val id:String,val revision:Int,val name:String,val unit:String,val sets:String,val amount:String,val load:String,val note:String)
private fun rowOf(x:JSONObject,a:JSONObject=x)=ProgramRow(x.getString("exerciseId"),x.getInt("exerciseRevision"),x.getString("name"),x.getString("unit"),a.optInt("sets").toString(),a.optInt("amount").toString(),if(a.isNull("load"))"" else a.optString("load"),a.optString("note"))
private fun amountLabel(unit:String)=when(unit){"seconds"->"Секунд";"minutes"->"Минут";else->"Повторений"}
private fun programLine(x:JSONObject,unit:String)=if(x.optInt("sets")==0)"Не выполнено" else x.optInt("sets").toString()+" × "+x.optInt("amount")+" "+amountLabel(unit).lowercase()+(if(x.isNull("load"))"" else " · "+x.optString("load")+" "+exerciseUnits[unit])
private fun ProgramRow.payload(plan:Boolean):JSONObject{
    val s=sets.toIntOrNull()?:throw IllegalArgumentException()
    val a=if(!plan&&s==0)0 else amount.toIntOrNull()?:throw IllegalArgumentException()
    val l=if(unit in listOf("kg","machine")&&s>0)load.replace(',','.').toDoubleOrNull()?.takeIf{it.isFinite()}?:throw IllegalArgumentException() else null
    require(s in (if(plan)1 else 0)..100 && a in (if(!plan&&s==0)0 else 1)..3600)
    val result=JSONObject().put("sets",s).put("amount",a).put("load",l?:JSONObject.NULL).put("note",note)
    if(plan)result.put("exerciseId",id).put("exerciseRevision",revision)
    return result
}
@Composable
internal fun NativeProgramDialog(token:String,groupId:String,clientId:String?,onDismiss:()->Unit,onAuthFailure:()->Unit){
    val scope=rememberCoroutineScope()
    var data by remember{mutableStateOf<JSONObject?>(null)}
    var busy by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    var mode by remember{mutableStateOf("view")}
    var rows by remember{mutableStateOf<List<ProgramRow>>(emptyList())}
    var historyOpen by remember{mutableStateOf(false)}
    var exerciseOpen by remember{mutableStateOf(false)}
    var search by remember{mutableStateOf("")}
    var discard by remember{mutableStateOf(false)}
    fun failure(e:Exception){error=(e as? NativeFailure)?.detail?.takeIf{it.isNotBlank()}?:"Не удалось выполнить операцию. Обнови данные.";if((e as? NativeFailure)?.status==401)onAuthFailure()}
    fun accept(x:JSONObject){data=x;mode="view";rows=emptyList()}
    suspend fun load(day:String?){try{accept(withContext(Dispatchers.IO){NativeApi.programs(token,groupId,clientId,day)})}catch(e:CancellationException){throw e}catch(e:Exception){failure(e)}finally{busy=false}}
    LaunchedEffect(token,groupId,clientId){load(null)}
    fun selectDay(day:String){
        if(busy)return
        try{LocalDate.parse(day)}catch(_:Exception){error="Укажи дату ДД.ММ.ГГГГ.";return}
        busy=true;error=null;scope.launch{load(day)}
    }
    fun close(){if(!busy||data==null){if(mode=="view")onDismiss() else discard=true}}
    val d=data
    fun save(){
        if(busy||d==null||clientId==null)return
        val body=try{
            require(rows.isNotEmpty())
            JSONObject().put("action",mode).put("clientId",clientId).put("date",d.getString("date")).put("revision",d.getInt("revision")).put("rows",JSONArray(rows.map{it.payload(mode=="plan")}))
        }catch(_:Exception){error="Проверь подходы, повторения и нагрузку.";return}
        busy=true;error=null
        scope.launch{try{accept(withContext(Dispatchers.IO){NativeApi.saveProgram(token,groupId,body)})}catch(e:CancellationException){throw e}catch(e:Exception){failure(e)}finally{busy=false}}
    }
    Dialog(onDismissRequest={close()},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false,dismissOnBackPress=!busy||data==null,dismissOnClickOutside=false)){
        ClientSheet(!busy||data==null,{close()},nested=true,guarded=mode!="view"){navigate->
            Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){TrenIconButton(R.drawable.ic_chevron_left,"Назад",navigate,!busy||data==null);Spacer(Modifier.width(8.dp));Text("Программа тренировок",fontSize=20.sp,fontWeight=FontWeight.Bold,textAlign=androidx.compose.ui.text.style.TextAlign.Center,modifier=Modifier.weight(1f));Spacer(Modifier.width((TrenDesignTokens.iconHit+8).dp))}
                ClientLoading(busy)
                error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    if(d!=null)PaymentDateWheel(d.getString("date"),"Дата тренировки",d.getString("today"),!busy&&mode=="view",true){if(it!=d.getString("date"))selectDay(it)}
                    if(d!=null){
                        val plan=d.getJSONArray("plan").objects()
                        val actual=d.optJSONArray("actual")
                        val dates=d.getJSONArray("dates").let{a->(0 until a.length()).map{a.getString(it)}}
                        if(mode=="view"){
                            if(dates.isNotEmpty())ShellButton("Выбрать из истории",{historyOpen=true},enabled=!busy)
                            if(historyOpen)DiaryDialog(onDismissRequest={historyOpen=false},title={Text("Даты тренировок")},
                                text={dates.forEach{day->ShellButton(TrenCalendarText.date(day),{historyOpen=false;selectDay(day)},primary=day==d.getString("date"))}},
                                confirmButton={ShellButton("Отмена",{historyOpen=false})})
                            if(d.optBoolean("hasOlder"))Text("Последние 100 дат. Другие даты можно открыть вручную.",fontSize=12.sp)
                            if(plan.isEmpty())Text("На эту дату программа не составлена.")
                            plan.forEachIndexed{i,x->
                                Text(x.getString("name"),fontWeight=FontWeight.SemiBold)
                                Text("План: "+programLine(x,x.getString("unit")))
                                x.optString("note").takeIf{it.isNotBlank()}?.let{Text(it,fontSize=13.sp)}
                                actual?.optJSONObject(i)?.let{a->Text("Факт: "+programLine(a,x.getString("unit")));a.optString("note").takeIf{it.isNotBlank()}?.let{Text(it,fontSize=13.sp)}}
                            }
                            if(clientId!=null){
                                if(actual==null)ShellButton(if(plan.isEmpty())"Создать план" else "Изменить план",{rows=plan.map{rowOf(it)};mode="plan"},enabled=!busy,primary=true)
                                val previous=dates.firstOrNull{it<d.getString("date")}
                                if(plan.isEmpty()&&previous!=null)ShellButton("Копировать предыдущую тренировку",{
                                    busy=true;error=null
                                    scope.launch{try{
                                        val old=withContext(Dispatchers.IO){NativeApi.programs(token,groupId,clientId,previous)}.getJSONArray("plan").objects()
                                        val active=d.getJSONArray("exercises").objects().filter{!it.optBoolean("archived")}.associateBy{it.getString("id")}
                                        rows=old.filter{active[it.getString("exerciseId")]?.optInt("revision")==it.getInt("exerciseRevision")}.map{rowOf(it)}
                                        mode="plan";if(rows.size!=old.size)error="Изменённые или архивные упражнения пропущены. Добавь их заново."
                                    }catch(e:CancellationException){throw e}catch(e:Exception){failure(e)}finally{busy=false}}
                                },enabled=!busy)
                                if(plan.isNotEmpty()&&d.getString("date")<=d.getString("today"))ShellButton(if(actual==null)"Записать выполнение" else "Исправить выполнение",{
                                    rows=plan.mapIndexed{i,x->if(actual!=null)rowOf(x,actual.getJSONObject(i)) else rowOf(x,JSONObject().put("sets",0).put("amount",0).put("load",JSONObject.NULL).put("note",""))};mode="actual"
                                },enabled=!busy,primary=true)
                            }
                        }else{
                            Text(if(mode=="plan")"План тренировки" else "Фактическое выполнение",fontWeight=FontWeight.Bold)
                            if(mode=="actual")Text("Ноль подходов — не выполнено. План не меняется.",fontSize=13.sp)
                            rows.forEachIndexed{i,row->
                                fun change(next:ProgramRow){rows=rows.toMutableList().apply{set(i,next)}}
                                Text(row.name,fontWeight=FontWeight.SemiBold)
                                ProgramNumber("Подходов",row.sets,!busy){change(row.copy(sets=it))}
                                ProgramNumber(amountLabel(row.unit),row.amount,!busy){change(row.copy(amount=it))}
                                if(row.unit in listOf("kg","machine"))ProgramNumber(exerciseUnits[row.unit].orEmpty(),row.load,!busy){change(row.copy(load=it))}
                                OutlinedTextField(row.note,{if(it.length<=300)change(row.copy(note=it))},label={Text("Комментарий")},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth())
                                if(mode=="plan")ShellButton("Убрать упражнение",{rows=rows.filterIndexed{n,_->n!=i}},enabled=!busy)
                                HorizontalDivider()
                            }
                            if(mode=="plan"&&rows.size<30)ShellButton("Добавить упражнение",{exerciseOpen=true;search=""},enabled=!busy)
                            ShellButton("Сохранить",{save()},enabled=!busy&&rows.isNotEmpty(),primary=true)
                            ShellButton("Отмена",{mode="view";rows=emptyList();error=null},enabled=!busy)
                        }
                    }
                }
            }
        }
        if(exerciseOpen&&d!=null)TrenPopupDialog(onDismissRequest={exerciseOpen=false},title={Text("Выбрать упражнение")},text={
            Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState())){
                OutlinedTextField(search,{search=it},label={Text("Поиск")},singleLine=true)
                d.getJSONArray("exercises").objects().filter{!it.optBoolean("archived")&&it.getString("name").contains(search,ignoreCase=true)}.forEach{x->
                    TrenTextButton(onClick={val unit=x.getString("unit");rows=rows+ProgramRow(x.getString("id"),x.getInt("revision"),x.getString("name"),unit,"1","1",if(unit in listOf("kg","machine"))"0" else "","");exerciseOpen=false}){Text(x.getString("name"))}
                }
            }
        },confirmButton={TrenTextButton(onClick={exerciseOpen=false}){Text("Закрыть")}})
        if(discard)TrenPopupDialog(onDismissRequest={discard=false},title={Text("Выйти без сохранения?")},confirmButton={TrenTextButton(onClick={discard=false;onDismiss()}){Text("Выйти")}},dismissButton={TrenTextButton(onClick={discard=false}){Text("Отмена")}})
    }
}
@Composable
private fun ProgramNumber(title:String,value:String,enabled:Boolean,onChange:(String)->Unit){
    OutlinedTextField(value,{if(it.length<=12)onChange(it)},label={Text(title)},singleLine=true,enabled=enabled,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),modifier=Modifier.fillMaxWidth())
}

// Client tab reads only the signed-in member's plan. Editing stays in the trainer sheet.
@Composable
internal fun ClientTrainingPlan(token:String,groupId:String,onAuthFailure:()->Unit,initialDate:String?){
    var date by rememberSaveable(initialDate){mutableStateOf(initialDate)}
    var retry by remember{mutableIntStateOf(0)}
    var data by remember{mutableStateOf<JSONObject?>(null)}
    var loading by remember{mutableStateOf(true)}
    var failed by remember{mutableStateOf(false)}
    LaunchedEffect(token,groupId,date,retry){
        loading=true
        failed=false
        try{
            data=withContext(Dispatchers.IO){NativeApi.programs(token,groupId,null,date)}
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            data=null
            failed=true
            if((e as? NativeFailure)?.status in listOf(401,403,404))onAuthFailure()
        }finally{loading=false}
    }
    Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
        if(failed){
            Text("Не удалось загрузить программу.")
            ShellButton("Повторить",{retry++})
        }
        ClientLoading(loading)
        data?.let{d->
            val day=d.getString("date")
            PaymentDateWheel(day,"Дата тренировки",d.getString("today"),!loading,true){if(it!=day)date=it}
            val dates=d.getJSONArray("dates")
            if(dates.length()>0){
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    for(i in 0 until dates.length()){
                        val value=dates.getString(i)
                        TrenTextButton({date=value},enabled=!loading&&day!=value){Text(TrenCalendarText.date(value))}
                    }
                }
            }
            val plan=d.getJSONArray("plan").objects()
            if(plan.isEmpty())Panel{Text("На этот день тренер пока не составил программу.")}
            plan.forEachIndexed{i,x->
                Panel{
                    Text(x.getString("name"),fontWeight=FontWeight.Bold,fontSize=17.sp)
                    Text(programLine(x,x.getString("unit")))
                    x.optString("note").takeIf{it.isNotBlank()}?.let{
                        Text("Рекомендации тренера",fontWeight=FontWeight.SemiBold,fontSize=14.sp)
                        Text(it)
                    }
                    d.optJSONArray("actual")?.optJSONObject(i)?.let{a->
                        Text("Факт: "+programLine(a,x.getString("unit")))
                        a.optString("note").takeIf{it.isNotBlank()}?.let{Text(it)}
                    }
                }
            }
        }
    }
}
