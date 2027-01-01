package ru.trenday.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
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
import org.json.JSONObject
import java.time.LocalDate

private val measurementLabels=linkedMapOf("weight" to "Вес, кг","chest" to "Грудь, см","waist" to "Талия, см","abdomen" to "Живот, см","hips" to "Бёдра, см","thigh" to "Бедро, см","arm" to "Рука, см")
private data class ProgressPoint(val date:String,val value:Double)

@Composable
internal fun NativeProgressDialog(token:String,groupId:String,clientId:String?,onDismiss:()->Unit,onAuthFailure:()->Unit){
    val scope=rememberCoroutineScope()
    var data by remember{mutableStateOf<JSONObject?>(null)}
    var busy by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    var editing by remember{mutableStateOf(false)}
    var fields by remember{mutableStateOf<Map<String,String>>(emptyMap())}
    var metric by remember{mutableStateOf("weight")}
    var workload by remember{mutableStateOf(0)}
    var metricsOpen by remember{mutableStateOf(false)}
    var workloadOpen by remember{mutableStateOf(false)}
    var discard by remember{mutableStateOf(false)}
    fun failure(e:Exception){error=(e as? NativeFailure)?.detail?.takeIf{it.isNotBlank()}?:"Не удалось выполнить операцию. Обнови данные.";if((e as? NativeFailure)?.status==401)onAuthFailure()}
    fun accept(x:JSONObject){data=x;editing=false}
    suspend fun load(day:String?){try{accept(withContext(Dispatchers.IO){NativeApi.progress(token,groupId,clientId,day)})}catch(e:CancellationException){throw e}catch(e:Exception){failure(e)}finally{busy=false}}
    LaunchedEffect(token,groupId,clientId){load(null)}
    fun selectDay(date:String){
        if(busy)return
        try{LocalDate.parse(date);require(date<=data?.optString("today").orEmpty())}catch(_:Exception){error="Укажи дату не позднее сегодняшней.";return}
        busy=true;error=null;scope.launch{load(date)}
    }
    fun close(){if(!busy||data==null){if(editing)discard=true else onDismiss()}}
    val d=data
    fun save(){
        if(busy||d==null||clientId==null)return
        val body=try{
            val values=JSONObject()
            fields.filterValues{it.isNotBlank()}.forEach{(key,value)->values.put(key,value.replace(',','.').toDouble().also{require(it.isFinite()&&it>0)})}
            require(values.length()>0)
            JSONObject().put("clientId",clientId).put("date",d.getString("date")).put("revision",d.getInt("revision")).put("values",values)
        }catch(_:Exception){error="Укажи хотя бы один корректный замер.";return}
        busy=true;error=null
        scope.launch{try{accept(withContext(Dispatchers.IO){NativeApi.saveProgress(token,groupId,body)})}catch(e:CancellationException){throw e}catch(e:Exception){failure(e)}finally{busy=false}}
    }
    Dialog(onDismissRequest={close()},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false,dismissOnBackPress=!busy||data==null,dismissOnClickOutside=false)){
        ClientSheet(!busy||data==null,{close()},nested=true,guarded=editing){navigate->
            Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(horizontal=TrenDesignTokens.formEdge.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){TrenIconButton(R.drawable.ic_chevron_left,"Назад",navigate,!busy||data==null);Spacer(Modifier.width(8.dp));Text("Прогресс",fontSize=TrenDesignTokens.typeHeading.sp,fontWeight=FontWeight.Medium,textAlign=androidx.compose.ui.text.style.TextAlign.Center,modifier=Modifier.weight(1f));Spacer(Modifier.width((TrenDesignTokens.iconHit+8).dp))}
                ClientLoading(busy)
                error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(TrenDesignTokens.formGap.dp)){
                    if(d!=null)PaymentDateWheel(d.getString("date"),"Дата замеров",d.getString("today"),!busy&&!editing,false){if(it!=d.getString("date"))selectDay(it)}
                    if(d!=null){
                        val values=d.getJSONObject("values")
                        if(editing){
                            measurementLabels.forEach{(key,title)->
                                TrenFormField(fields[key].orEmpty(),{if(it.length<=12)fields=fields+(key to it)},label={Text(title)},singleLine=true,enabled=!busy,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),modifier=Modifier.fillMaxWidth())
                            }
                            Text("Неизмеренные показатели оставь пустыми. Данные за дату заменяются.",fontSize=TrenDesignTokens.typeCaption.sp)
                            ShellButton("Сохранить замеры",{save()},enabled=!busy,primary=true)
                            ShellButton("Отмена",{editing=false;error=null},enabled=!busy)
                        }else{
                            if(values.length()==0)Text("На эту дату замеров нет.")
                            measurementLabels.forEach{(key,title)->if(values.has(key))Text(title+": "+values.optString(key))}
                            if(clientId!=null)ShellButton(if(values.length()==0)"Внести замеры" else "Изменить замеры",{
                                fields=measurementLabels.keys.associateWith{if(values.has(it))values.optString(it) else ""};editing=true;error=null
                            },enabled=!busy,primary=true)
                            HorizontalDivider()
                            Text("Динамика замеров",fontWeight=FontWeight.Medium)
                            Box{
                                ShellButton(measurementLabels[metric].orEmpty(),{metricsOpen=true},enabled=!busy)
                                if(metricsOpen)DiaryDialog(onDismissRequest={metricsOpen=false},title={Text("Показатель")},
                                    text={measurementLabels.forEach{(key,title)->ShellButton(title,{metric=key;metricsOpen=false},selected=metric==key)}},
                                    confirmButton={ShellButton("Отмена",{metricsOpen=false})})
                            }
                            val points=d.getJSONArray("measurements").objects().mapNotNull{row->val v=row.getJSONObject("values");if(v.has(metric))ProgressPoint(row.getString("date"),v.getDouble(metric)) else null}.reversed()
                            ProgressGraph(points,if(metric=="weight")"кг" else "см")
                            if(d.optBoolean("hasOlderMeasurements"))Text("Последние 100 дат замеров.",fontSize=TrenDesignTokens.typeCaption.sp)
                            HorizontalDivider()
                            Text("Рабочие веса",fontWeight=FontWeight.Medium)
                            val works=d.getJSONArray("workloads").objects()
                            if(works.isEmpty())Text("Нет записанных фактических нагрузок.")
                            else{
                                val s=works[workload.coerceIn(0,works.lastIndex)]
                                fun title(x:JSONObject)=x.getString("name")+" · "+exerciseUnits[x.getString("unit")]+" · ред. "+x.getInt("exerciseRevision")
                                Box{
                                    ShellButton(title(s),{workloadOpen=true},enabled=!busy)
                                    if(workloadOpen)DiaryDialog(onDismissRequest={workloadOpen=false},title={Text("Упражнение")},
                                        text={works.forEachIndexed{i,x->ShellButton(title(x),{workload=i;workloadOpen=false},selected=x==s)}},
                                        confirmButton={ShellButton("Отмена",{workloadOpen=false})})
                                }
                                ProgressGraph(s.getJSONArray("points").objects().map{ProgressPoint(it.getString("date"),it.getDouble("value"))},if(s.getString("unit")=="kg")"кг" else "ед. тренажёра")
                                Text("Максимальная фактическая нагрузка за дату. Версии упражнения и единицы не смешиваются.",fontSize=TrenDesignTokens.typeCaption.sp)
                            }
                            if(d.optBoolean("hasOlderWorkouts"))Text("Последние 100 дат с записью выполнения.",fontSize=TrenDesignTokens.typeCaption.sp)
                        }
                    }
                }
            }
        }
        if(discard)TrenPopupDialog(onDismissRequest={discard=false},title={Text("Выйти без сохранения?")},confirmButton={TrenTextButton(danger=true,onClick={discard=false;onDismiss()}){Text("Выйти")}},dismissButton={TrenTextButton(onClick={discard=false}){Text("Отмена")}})
    }
}
@Composable
private fun ProgressGraph(points:List<ProgressPoint>,unit:String){
    if(points.isEmpty()){Text("Нет данных для графика.");return}
    val low=points.minOf{it.value};val high=points.maxOf{it.value}
    val span=(high-low).takeIf{it>0}?:1.0
    val start=LocalDate.parse(points.first().date).toEpochDay()
    val duration=(LocalDate.parse(points.last().date).toEpochDay()-start).coerceAtLeast(1)
    val color=MaterialTheme.colorScheme.primary
    var showValues by remember(points){mutableStateOf(false)}
    Text("Последнее: "+points.last().value+" "+unit,fontWeight=FontWeight.Medium)
    Text("Мин. "+low+" · Макс. "+high,fontSize=TrenDesignTokens.typeCaption.sp)
    Canvas(Modifier.fillMaxWidth().height(150.dp)){
        val pad=12.dp.toPx()
        val coords=points.map{p->Offset(pad+((LocalDate.parse(p.date).toEpochDay()-start).toDouble()/duration).toFloat()*(size.width-2*pad),size.height-pad-((p.value-low)/span).toFloat()*(size.height-2*pad))}
        coords.zipWithNext().forEach{(a,b)->drawLine(color,a,b,strokeWidth=2.dp.toPx())}
        coords.forEach{drawCircle(color,3.dp.toPx(),it)}
    }
    Text(TrenCalendarText.date(points.first().date)+" — "+TrenCalendarText.date(points.last().date),fontSize=TrenDesignTokens.typeCaption.sp)
    ShellButton(if(showValues)"Скрыть значения" else "Значения по датам",{showValues=!showValues})
    if(showValues)points.asReversed().forEach{Text(TrenCalendarText.date(it.date)+" · "+it.value+" "+unit,fontSize=TrenDesignTokens.typeCaption.sp)}
}
