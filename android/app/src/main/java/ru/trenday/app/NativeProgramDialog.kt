package ru.trenday.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.appleuikit.glass.GlassSearch
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.rotate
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

internal data class ProgramRow(val id:String,val revision:Int,val name:String,val unit:String,val sets:String,val amount:String,val load:String,val note:String,val rest:String="")
private fun rowOf(x:JSONObject,a:JSONObject=x)=ProgramRow(x.getString("exerciseId"),x.getInt("exerciseRevision"),x.getString("name"),x.getString("unit"),a.optInt("sets").toString(),a.optInt("amount").toString(),if(a.isNull("load"))"" else a.optString("load"),a.optString("note"),x.optString("rest",""))
private fun amountLabel(unit:String)=when(unit){"seconds"->"Секунд";"minutes"->"Минут";else->"Повторений"}
private fun programLine(x:JSONObject,unit:String):String{
    val sets=x.getInt("sets")
    if(sets==0)return "Не выполнено"
    val timed=unit=="seconds"||unit=="minutes"
    val prefix=if(timed&&sets==1)"" else "$sets × "
    val suffix=when(unit){"seconds"->"сек";"minutes"->"мин";else->"повт."}
    val weight=if(x.isNull("load"))"" else " · "+x.optString("load")+(if(unit=="kg")" кг" else " ед.")
    return prefix+x.getInt("amount")+" "+suffix+weight
}
private fun ProgramRow.payload(plan:Boolean):JSONObject{
    val s=sets.toIntOrNull()?:throw IllegalArgumentException()
    val a=if(!plan&&s==0)0 else amount.toIntOrNull()?:throw IllegalArgumentException()
    val l=if(unit in listOf("kg","machine")&&s>0)load.replace(',','.').toDoubleOrNull()?.takeIf{it.isFinite()}?:throw IllegalArgumentException() else null
    require(s in (if(plan)1 else 0)..100 && a in (if(!plan&&s==0)0 else 1)..3600)
    val result=JSONObject().put("sets",s).put("amount",a).put("load",l?:JSONObject.NULL).put("note",note)
    if(plan&&rest.isNotBlank())result.put("rest",rest.toInt().also{require(it in 0..3600)})
    if(plan)result.put("exerciseId",id).put("exerciseRevision",revision)
    return result
}
@Composable
internal fun NativeProgramDialog(token:String,groupId:String,clientId:String?,onDismiss:()->Unit,onAuthFailure:()->Unit,initialDay:String?=null){
    val scope=rememberCoroutineScope()
    var data by remember{mutableStateOf<JSONObject?>(null)}
    var busy by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    var mode by remember{mutableStateOf("view")}
    var rows by remember{mutableStateOf<List<ProgramRow>>(emptyList())}
    var historyOpen by remember{mutableStateOf(false)}
    var templates by remember{mutableStateOf(false)}
    var title by remember{mutableStateOf("")}
    var discard by remember{mutableStateOf(false)}
    fun failure(e:Exception){error=(e as? NativeFailure)?.detail?.takeIf{it.isNotBlank()}?:"Не удалось выполнить операцию. Обнови данные.";if((e as? NativeFailure)?.status==401)onAuthFailure()}
    fun accept(x:JSONObject){data=x;title=x.optString("title");mode="view";rows=emptyList()}
    suspend fun load(day:String?){try{accept(withContext(Dispatchers.IO){NativeApi.programs(token,groupId,clientId,day)})}catch(e:CancellationException){throw e}catch(e:Exception){failure(e)}finally{busy=false}}
    LaunchedEffect(token,groupId,clientId,initialDay){load(initialDay)}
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
            JSONObject().apply{if(mode=="plan")put("title",title.trim())}.put("action",mode).put("clientId",clientId).put("date",d.getString("date")).put("revision",d.getInt("revision")).put("rows",JSONArray(rows.map{it.payload(mode=="plan")}))
        }catch(_:Exception){error="Проверь подходы, повторения и нагрузку.";return}
        busy=true;error=null
        scope.launch{try{accept(withContext(Dispatchers.IO){NativeApi.saveProgram(token,groupId,body)})}catch(e:CancellationException){throw e}catch(e:Exception){failure(e)}finally{busy=false}}
    }
    Dialog(onDismissRequest={close()},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false,dismissOnBackPress=!busy||data==null,dismissOnClickOutside=false)){
        ClientSheet(!busy||data==null,{close()},nested=true,guarded=mode!="view"){navigate->
            Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(horizontal=TrenDesignTokens.formEdge.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){TrenIconButton(R.drawable.ic_chevron_left,"Назад",navigate,!busy||data==null);Spacer(Modifier.width(8.dp));Text("Программа тренировок",fontSize=TrenDesignTokens.typeHeading.sp,fontWeight=FontWeight.Medium,textAlign=androidx.compose.ui.text.style.TextAlign.Center,modifier=Modifier.weight(1f));Spacer(Modifier.width((TrenDesignTokens.iconHit+8).dp))}
                ClientLoading(busy)
                error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                val scroll=key(mode){rememberScrollState()}
                Column(Modifier.weight(1f).verticalScroll(scroll),verticalArrangement=Arrangement.spacedBy(TrenDesignTokens.formGap.dp)){
                    if(d!=null)PaymentDateWheel(d.getString("date"),"Дата тренировки",d.getString("today"),!busy&&mode=="view",true){if(it!=d.getString("date"))selectDay(it)}
                    if(d!=null){
                        val plan=d.getJSONArray("plan").objects()
                        val actual=d.optJSONArray("actual")
                        val dates=d.getJSONArray("dates").let{a->(0 until a.length()).map{a.getString(it)}}
                        if(mode=="view"){
                            if(dates.isNotEmpty())ShellButton("Выбрать из истории",{historyOpen=true},enabled=!busy)
                            if(historyOpen)DiaryDialog(onDismissRequest={historyOpen=false},title={Text("Даты тренировок")},
                                text={dates.forEach{day->ShellButton(TrenCalendarText.date(day),{historyOpen=false;selectDay(day)},selected=day==d.getString("date"))}},
                                confirmButton={ShellButton("Отмена",{historyOpen=false})})
                            if(d.optBoolean("hasOlder"))Text("Последние 100 дат. Другие даты можно открыть вручную.",fontSize=TrenDesignTokens.typeCaption.sp)
                            if(d.optString("title").isNotBlank())Text(d.getString("title"),fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeHeading.sp)
                            if(plan.isEmpty())Text("На эту дату программа не составлена.")
                            plan.forEachIndexed{i,x->
                                Text(x.getString("name"),fontWeight=FontWeight.Medium)
                                Text("План: "+programLine(x,x.getString("unit")))
                                if(x.optInt("rest")>0)Text("Отдых · "+clock(x.getInt("rest")),fontSize=TrenDesignTokens.typeCaption.sp)
                                x.optString("note").takeIf{it.isNotBlank()}?.let{Text(it,fontSize=TrenDesignTokens.typeCaption.sp)}
                                actual?.optJSONObject(i)?.let{a->Text("Факт: "+(a.optJSONArray("setDetails")?.objects()?.joinToString(" / "){programLine(JSONObject(it.toString()).put("sets",1),x.getString("unit"))}?.ifBlank{"Не выполнено"}?:programLine(a,x.getString("unit"))));a.optString("note").takeIf{it.isNotBlank()}?.let{Text(it,fontSize=TrenDesignTokens.typeCaption.sp)}}
                            }
                            if(clientId!=null){
                                if(actual==null&&d.isNull("startedAt"))TrenNavigationRow("Выбрать комплекс",{templates=true},enabled=!busy)
                                if(actual==null&&d.isNull("startedAt"))TrenNavigationRow(if(plan.isEmpty())"Создать план" else "Изменить план",{title=d.optString("title");rows=plan.map{rowOf(it)};mode="plan"},enabled=!busy)
                                val previous=dates.firstOrNull{it<d.getString("date")}
                                if(plan.isEmpty()&&previous!=null)ShellButton("Копировать предыдущую тренировку",{
                                    busy=true;error=null
                                    scope.launch{try{
                                        val source=withContext(Dispatchers.IO){NativeApi.programs(token,groupId,clientId,previous)}
                                        title=source.optString("title")
                                        val old=source.getJSONArray("plan").objects()
                                        val active=d.getJSONArray("exercises").objects().filter{!it.optBoolean("archived")}.associateBy{it.getString("id")}
                                        rows=old.filter{active[it.getString("exerciseId")]?.optInt("revision")==it.getInt("exerciseRevision")}.map{rowOf(it)}
                                        mode="plan";if(rows.size!=old.size)error="Изменённые или архивные упражнения пропущены. Добавь их заново."
                                    }catch(e:CancellationException){throw e}catch(e:Exception){failure(e)}finally{busy=false}}
                                },enabled=!busy)
                                if(plan.isNotEmpty()&&d.getString("date")<=d.getString("today"))TrenNavigationRow("Внести результаты",{
                                    mode="execution"
                                },enabled=!busy)
                            }
                        }else if(mode=="execution"){
                            SharedWorkout(token,groupId,d,{data=it},onAuthFailure)
                            ShellButton("Назад",{mode="view"},enabled=!busy)
                        }else{
                            Text(if(mode=="plan")"План тренировки" else "Фактическое выполнение",fontWeight=FontWeight.Medium)
                            if(mode=="actual")Text("Ноль подходов — не выполнено. План не меняется.",fontSize=TrenDesignTokens.typeCaption.sp)
                            if(mode=="plan")Text("Изменения относятся только к этой дате и клиенту.",fontSize=TrenDesignTokens.typeCaption.sp)
                            WorkoutFields(title,{title=it},rows,{rows=it},d.getJSONArray("exercises").objects(),mode=="plan",busy)
                            ShellButton("Сохранить",{save()},enabled=!busy&&rows.isNotEmpty(),primary=true)
                            ShellButton("Отмена",{mode="view";rows=emptyList();error=null},enabled=!busy)
                        }
                    }
                }
            }
        }
        if(templates&&d!=null)TemplateLibrary(token,groupId,d.getJSONArray("exercises").objects(),{templates=false},onAuthFailure){name,copy->
            title=name;rows=copy;mode="plan";templates=false;error=null
        }
        if(discard)TrenPopupDialog(onDismissRequest={discard=false},title={Text("Выйти без сохранения?")},confirmButton={TrenTextButton(danger=true,onClick={discard=false;onDismiss()}){Text("Выйти")}},dismissButton={TrenTextButton(onClick={discard=false}){Text("Отмена")}})
    }
}
@Composable
private fun ProgramNumber(title:String,value:String,enabled:Boolean,onChange:(String)->Unit){
    TrenFormField(value,{if(it.length<=12)onChange(it)},label={Text(title)},singleLine=true,enabled=enabled,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),modifier=Modifier.fillMaxWidth())
}

// Both roles share the same execution editor and server revision.
@Composable
internal fun ClientTrainingPlan(token:String,groupId:String,onAuthFailure:()->Unit,date:String,onUpdated:()->Unit={}){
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
            if(d.getJSONArray("plan").length()==0)Text("На эту дату программа не составлена.")
            else SharedWorkout(token,groupId,d,{data=it;onUpdated()},onAuthFailure)
        }
    }
}

private data class ActualSet(val amount:String,val load:String)
private fun actualSets(d:JSONObject,index:Int):List<ActualSet>{
    val actual=d.optJSONArray("actual")?.optJSONObject(index)?:return emptyList()
    fun read(a:JSONObject)=ActualSet(a.optString("amount"),if(a.isNull("load"))"" else a.optString("load"))
    return actual.optJSONArray("setDetails")?.objects()?.map(::read)?:List(actual.optInt("sets").coerceIn(0,100)){read(actual)}
}
@Composable
private fun SharedWorkout(token:String,groupId:String,d:JSONObject,accept:(JSONObject)->Unit,onAuthFailure:()->Unit){
    val plan=d.getJSONArray("plan").objects()
    if(plan.isEmpty())return
    val revision=d.getInt("revision")
    val day=d.getString("date")
    val scope=rememberCoroutineScope()
    var expanded by remember(day,d.optString("clientId")){mutableIntStateOf(if(d.isNull("startedAt"))-1 else 0)}
    var draft by remember(day,revision){mutableStateOf(plan.indices.map{actualSets(d,it)})}
    var notes by remember(day,revision){mutableStateOf(plan.indices.map{d.optJSONArray("actual")?.optJSONObject(it)?.optString("note").orEmpty()})}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    val started=if(d.isNull("startedAt"))null else runCatching{java.time.OffsetDateTime.parse(d.getString("startedAt")).toInstant().toEpochMilli()}.getOrNull()
    val finished=if(d.isNull("finishedAt"))null else runCatching{java.time.OffsetDateTime.parse(d.getString("finishedAt")).toInstant().toEpochMilli()}.getOrNull()
    val active=started!=null&&finished==null
    val editable=day<=d.getString("today")
    var now by remember{mutableLongStateOf(System.currentTimeMillis())}
    LaunchedEffect(started,finished){while(active){now=System.currentTimeMillis();kotlinx.coroutines.delay(1000)}}
    fun change(i:Int,sets:List<ActualSet>){draft=draft.toMutableList().apply{set(i,sets)}}
    fun send(action:String){
        if(busy)return
        val rows=try{JSONArray(if(action=="start")emptyList<JSONObject>() else plan.mapIndexed{i,row->
            val weighted=row.getString("unit") in listOf("kg","machine")
            val details=draft[i].map{set->
                val amount=set.amount.toInt().also{require(it in 1..3600)}
                val load=if(weighted)set.load.replace(',','.').toDouble().also{require(it.isFinite()&&it in 0.0..10000.0)}else null
                JSONObject().put("amount",amount).put("load",load?:JSONObject.NULL)
            }
            JSONObject().put("sets",details.size).put("amount",details.maxOfOrNull{it.getInt("amount")}?:0)
                .put("load",if(weighted)details.maxOfOrNull{it.getDouble("load")}?:JSONObject.NULL else JSONObject.NULL)
                .put("note",notes[i]).put("setDetails",JSONArray(details))
        })}catch(_:Exception){error="Проверь вес и повторения каждого подхода.";return}
        val body=JSONObject().put("action",action).put("clientId",d.getString("clientId")).put("date",day).put("revision",revision).put("rows",rows)
        busy=true;error=null
        scope.launch{
            try{accept(withContext(Dispatchers.IO){NativeApi.saveProgram(token,groupId,body)});if(action=="start")expanded=0}
            catch(e:CancellationException){throw e}
            catch(e:Exception){error=(e as? NativeFailure)?.detail?:"Не удалось сохранить тренировку.";if((e as? NativeFailure)?.status==401)onAuthFailure()}
            finally{busy=false}
        }
    }
    Panel{
        Text(d.optString("title").ifBlank{"Тренировка"},fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeHeading.sp)
        Text("Упражнений: "+plan.size+" · Подходов по плану: "+plan.sumOf{it.getInt("sets")})
        if(started!=null)Text((if(active)"Тренировка идёт · " else "Длительность · ")+clock((((finished?:now)-started)/1000).coerceIn(0,Int.MAX_VALUE.toLong()).toInt()),fontWeight=FontWeight.Medium)
        if(editable&&started==null)ShellButton("Начать тренировку",{send("start")},enabled=!busy,primary=true)
    }
    val state=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    plan.forEachIndexed{i,row->
        Panel{
            val open=expanded==i
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable{expanded=if(open)-1 else i},verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){
                    Text("${i+1}. "+row.getString("name"),fontWeight=FontWeight.Medium)
                    Text("План: "+programLine(row,row.getString("unit")),color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_chevron_right),if(open)"Свернуть" else "Подробнее",Modifier.size(20.dp).rotate(if(open)90f else 0f))
            }
            if(open){
                row.optString("note").takeIf{it.isNotBlank()}?.let{Text(it)}
                state.SaveableStateProvider("$day-$i"){
                    val seconds=when(row.getString("unit")){"seconds"->row.getInt("amount");"minutes"->60*row.getInt("amount");else->0}
                    if(seconds>0)WorkoutTimer("Упражнение",seconds)
                    if(row.optInt("rest")>0)WorkoutTimer("Отдых",row.getInt("rest"))
                }
                val sets=draft[i]
                sets.forEachIndexed{n,set->
                    fun update(next:ActualSet)=change(i,sets.toMutableList().apply{this[n]=next})
                    Text("Подход ${n+1}",fontWeight=FontWeight.Medium)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        Box(Modifier.weight(1f)){ProgramNumber(amountLabel(row.getString("unit")),set.amount,editable&&!busy){update(set.copy(amount=it))}}
                        if(row.getString("unit") in listOf("kg","machine"))Box(Modifier.weight(1f)){
                            ProgramNumber(if(row.getString("unit")=="kg")"Вес, кг" else "Нагрузка",set.load,editable&&!busy){update(set.copy(load=it))}
                        }
                    }
                    if(editable)ShellButton("Убрать подход",{change(i,sets.filterIndexed{j,_->j!=n})},enabled=!busy)
                }
                if(editable&&sets.size<100)ShellButton("Добавить подход",{change(i,sets+ActualSet("",""))},enabled=!busy)
                TrenFormField(notes[i],{v->if(v.length<=300)notes=notes.toMutableList().apply{this[i]=v}},
                    label={Text("Комментарий к выполнению")},enabled=editable&&!busy,modifier=Modifier.fillMaxWidth())
            }
        }
    }
    error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
    if(editable){
        ShellButton("Сохранить результаты",{send("actual")},enabled=!busy)
        if(active)ShellButton("Закончить тренировку",{send("finish")},enabled=!busy,primary=true)
    }
}

private fun clock(seconds:Int)="%02d:%02d".format(seconds/60,seconds%60)

@Composable
private fun WorkoutTimer(label:String,seconds:Int){
    var end by rememberSaveable(seconds){mutableLongStateOf(0L)}
    var left by rememberSaveable(seconds){mutableIntStateOf(seconds)}
    LaunchedEffect(end){
        while(end>0){
            left=((end-android.os.SystemClock.elapsedRealtime()+999)/1000).coerceAtLeast(0L).toInt()
            if(left==0){end=0L;break}
            kotlinx.coroutines.delay(200)
        }
    }
    Text(label+" · "+(if(left==0)"Время вышло" else clock(left)),fontWeight=FontWeight.Medium)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        TrenGlassAction(modifier=Modifier.weight(1f),onClick={
            if(end>0)end=0L else{
                if(left==0)left=seconds
                end=android.os.SystemClock.elapsedRealtime()+left*1000L
            }
        }){Text(when{end>0->"Пауза";left in 1 until seconds->"Продолжить";else->"Старт"})}
        if(left!=seconds||end>0)TrenGlassAction(modifier=Modifier.weight(1f),onClick={end=0L;left=seconds}){Text("Сбросить")}
    }
}

@Composable
private fun WorkoutFields(title:String,rename:(String)->Unit,rows:List<ProgramRow>,setRows:(List<ProgramRow>)->Unit,
                          catalogue:List<JSONObject>,plan:Boolean,busy:Boolean){
    var picker by remember{mutableStateOf(false)}
    if(plan)TrenFormField(title,{if(it.length<=80)rename(it)},label={Text("Название тренировки")},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth())
    rows.forEachIndexed{i,row->
        fun change(next:ProgramRow)=setRows(rows.toMutableList().apply{set(i,next)})
        fun move(to:Int)=setRows(rows.toMutableList().apply{add(to,removeAt(i))})
        Panel{
            Text("${i+1}. "+row.name,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Box(Modifier.weight(1f)){ProgramNumber("Подходы",row.sets,!busy){change(row.copy(sets=it))}}
                Box(Modifier.weight(1f)){ProgramNumber(amountLabel(row.unit),row.amount,!busy){change(row.copy(amount=it))}}
            }
            if(row.unit in listOf("kg","machine"))ProgramNumber(if(plan)if(row.unit=="kg")"Рекомендуемый вес, кг" else "Рекомендуемая нагрузка" else exerciseUnits[row.unit].orEmpty(),row.load,!busy){change(row.copy(load=it))}
            if(plan)ProgramNumber("Отдых, сек",row.rest,!busy){change(row.copy(rest=it))}
            TrenFormField(row.note,{if(it.length<=300)change(row.copy(note=it))},label={Text("Комментарий")},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth())
            if(plan)Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                if(i>0)TrenTextButton({move(i-1)},enabled=!busy){Text("Выше")}
                if(i<rows.lastIndex)TrenTextButton({move(i+1)},enabled=!busy){Text("Ниже")}
                TrenTextButton({setRows(rows.filterIndexed{n,_->n!=i})},enabled=!busy){Text("Убрать")}
            }
        }
    }
    if(plan&&rows.size<30)ShellButton("Добавить упражнения",{picker=true},enabled=!busy)
    if(picker)TrenFullScreen("Упражнения",false,{picker=false},true){
        var query by remember{mutableStateOf("")}
        var category by remember{mutableStateOf("")}
        var chosen by remember{mutableStateOf<List<JSONObject>>(emptyList())}
        CardChoice("Категория",mapOf("" to "Все категории")+exerciseCategories,category,true){category=it}
        val matches=catalogue.filter{!it.optBoolean("archived")&&(category.isEmpty()||it.optString("category")==category)&&it.getString("name").contains(query.trim(),true)}
        val theme=LocalTrenGlassTheme.current
        val searchBackdrop=rememberLayerBackdrop()
        Box(Modifier.weight(1f).fillMaxWidth()){
            Column(Modifier.fillMaxSize().then(if(android.os.Build.VERSION.SDK_INT>=33)Modifier.layerBackdrop(searchBackdrop) else Modifier)
                .background(theme.background).verticalScroll(rememberScrollState())){
                if(matches.isEmpty())Text("Ничего не найдено")
                matches.forEach{x->
                    val active=x in chosen
                    Row(Modifier.fillMaxWidth().background(theme.card).toggleable(value=active,enabled=active||chosen.size+rows.size<30,role=Role.Checkbox,
                        onValueChange={chosen=if(active)chosen-x else chosen+x}).heightIn(min=48.dp).padding(horizontal=16.dp,vertical=8.dp),
                        verticalAlignment=Alignment.CenterVertically){
                        Text(x.getString("name"),Modifier.weight(1f),fontSize=TrenDesignTokens.typeBody.sp)
                        Box(Modifier.size(24.dp),contentAlignment=Alignment.Center){
                            if(active)Text("✓",fontSize=TrenDesignTokens.typeHeading.sp,color=theme.accent)
                        }
                    }
                    HorizontalDivider(thickness=.5.dp,color=theme.separator)
                }
                Spacer(Modifier.height(64.dp))
            }
            GlassSearch(query,{query=it},searchBackdrop,theme,Modifier.align(Alignment.BottomCenter),
                placeholder="Поиск упражнения")
        }
        ShellButton("Добавить · "+chosen.size,{
            setRows(rows+chosen.map{x->
                val u=x.getString("unit")
                ProgramRow(x.getString("id"),x.getInt("revision"),x.getString("name"),u,"1","1",if(u in listOf("kg","machine"))"0" else "","")
            })
            picker=false
        },enabled=chosen.isNotEmpty(),primary=true)
    }
}

@Composable
internal fun TemplateLibrary(token:String,groupId:String,catalogue:List<JSONObject>,close:()->Unit,
                            authFailure:()->Unit,choose:((String,List<ProgramRow>)->Unit)?=null){
    val scope=rememberCoroutineScope()
    var list by remember{mutableStateOf<List<JSONObject>>(emptyList())}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    var editing by remember{mutableStateOf<JSONObject?>(null)}
    var title by remember{mutableStateOf("")}
    var rows by remember{mutableStateOf<List<ProgramRow>>(emptyList())}
    var archive by remember{mutableStateOf(false)}
    var discard by remember{mutableStateOf(false)}
    fun update(body:JSONObject?=null){
        if(busy)return
        busy=true;error=""
        scope.launch{
            try{
                list=withContext(Dispatchers.IO){NativeApi.templates(token,groupId,body)}.getJSONArray("templates").objects()
                editing=null
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                if((e as? NativeFailure)?.status==401)authFailure()
                error=(e as? NativeFailure)?.detail?:"Не удалось загрузить комплексы. Проверь подключение."
            }finally{busy=false}
        }
    }
    LaunchedEffect(groupId){update()}
    fun save(archived:Boolean){
        val item=editing?:return
        val body=try{
            JSONObject().put("id",item.getString("id")).put("revision",item.optInt("revision"))
                .put("title",title.trim()).put("archived",archived).put("rows",JSONArray(rows.map{it.payload(true)}))
        }catch(_:Exception){error="Проверь подходы, повторы, нагрузку и отдых.";return}
        update(body)
    }
    val item=editing
    TrenFullScreen(if(item==null)"Комплексы" else "Тренировочный день",busy,
        {if(!busy){if(item==null)close() else discard=true}},true){
        ClientLoading(busy)
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        if(item==null){
            if(choose==null){
                TrenSegments(listOf("Активные","Архив"),if(archive)1 else 0,!busy){archive=it==1}
                if(!archive)ShellButton("Создать комплекс",{
                    title="";rows=emptyList();error=""
                    editing=JSONObject().put("id",java.util.UUID.randomUUID().toString())
                },enabled=!busy,primary=true)
            }else Text("Выбери комплекс и настрой копию для клиента перед сохранением.")
            val shown=list.filter{it.optBoolean("archived")==archive}
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(TrenDesignTokens.formGap.dp)){
                if(!busy&&shown.isEmpty())Text(if(archive)"Архив пуст" else "Пока нет комплексов. Их можно создать в справочнике упражнений.")
                shown.forEach{template->
                    val copy=template.getJSONArray("plan").objects().map{rowOf(it)}
                    val stale=copy.any{r->catalogue.none{it.getString("id")==r.id&&it.getInt("revision")==r.revision&&!it.optBoolean("archived")}}
                    val name=template.getString("title")
                    val summary="Упражнений: "+copy.size+" · Подходов: "+copy.sumOf{it.sets.toInt()}+"\n"+copy.joinToString(" · "){it.name}
                    if(choose==null){
                        TrenNavigationRow(name,{error="";title=name;rows=copy;editing=template},enabled=!busy,subtitle=summary)
                        if(stale)Text("В справочнике замени изменённые или архивные упражнения.",color=MaterialTheme.colorScheme.error,fontSize=TrenDesignTokens.typeCaption.sp)
                    }else Panel{
                        Text(name,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp)
                        Text(summary,fontSize=TrenDesignTokens.typeCaption.sp)
                        if(stale)Text("В справочнике замени изменённые или архивные упражнения.",color=MaterialTheme.colorScheme.error)
                        ShellButton("Выбрать",{choose(name,copy)},enabled=!busy&&!stale)
                    }
                }
            }
        }else{
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(TrenDesignTokens.formGap.dp)){
                WorkoutFields(title,{title=it},rows,{rows=it},catalogue,true,busy)
                if(item.optInt("revision")>0)ShellButton(if(archive)"Восстановить" else "Перенести в архив",{save(!archive)},enabled=!busy&&rows.isNotEmpty()&&title.isNotBlank())
            }
            ShellButton("Сохранить комплекс",{save(archive)},enabled=!busy&&rows.isNotEmpty()&&title.isNotBlank(),primary=true)
        }
    }
    if(discard)DiaryDialog({discard=false},{Text("Выйти без сохранения?")},{Text("Изменения комплекса будут потеряны.")},
        {ShellButton("Выйти",{editing=null;discard=false;error=""},danger=true)},
        {ShellButton("Продолжить",{discard=false})})
}
