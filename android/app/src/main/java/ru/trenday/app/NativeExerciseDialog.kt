package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import dev.appleuikit.glass.GlassSearch
import androidx.compose.ui.res.painterResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

internal val exerciseCategories=linkedMapOf("legs" to "Ноги","glutes" to "Ягодицы","back" to "Спина","chest" to "Грудь","shoulders" to "Плечи","arms" to "Руки","core" to "Кор","cardio" to "Кардио","mobility" to "Мобильность","other" to "Другое")
internal val exerciseUnits=linkedMapOf("kg" to "Килограммы","machine" to "Единицы тренажёра","bodyweight" to "Вес тела","seconds" to "Секунды","minutes" to "Минуты")

@Composable
internal fun NativeExerciseDialog(token:String,groupId:String,onDismiss:()->Unit,onAuthFailure:()->Unit){
    val scope=rememberCoroutineScope()
    var data by remember{mutableStateOf<JSONObject?>(null)}
    var busy by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    var query by remember{mutableStateOf("")}
    var category by remember{mutableStateOf("")}
    var archived by remember{mutableStateOf(false)}
    var editing by remember{mutableStateOf<JSONObject?>(null)}
    var confirm by remember{mutableStateOf<JSONObject?>(null)}
    fun failure(e:Exception){
        error=(e as? NativeFailure)?.detail?.takeIf{it.isNotBlank()}?:"Не удалось выполнить операцию. Проверь подключение."
        if((e as? NativeFailure)?.status==401)onAuthFailure()
    }
    suspend fun load(){
        try{data=withContext(Dispatchers.IO){NativeApi.exercises(token,groupId)}}
        catch(e:CancellationException){throw e}
        catch(e:Exception){failure(e)}
        finally{busy=false}
    }
    LaunchedEffect(token,groupId){load()}
    fun save(body:JSONObject){
        if(busy)return
        busy=true;error=null
        scope.launch{
            try{
                data=withContext(Dispatchers.IO){NativeApi.saveExercise(token,groupId,body)}
                editing=null
                archived=body.getBoolean("archived")
                if(category.isNotEmpty()&&category!=body.getString("category"))category=""
                if(!body.getString("name").contains(query.trim(),ignoreCase=true))query=""
            }
            catch(e:CancellationException){throw e}
            catch(e:Exception){failure(e)}
            finally{busy=false}
        }
    }
    val rows=data?.optJSONArray("exercises")?.objects().orEmpty().filter{
        it.optBoolean("archived")==archived&&(category.isEmpty()||it.optString("category")==category)&&it.optString("name").contains(query.trim(),ignoreCase=true)
    }

    var templates by remember{mutableStateOf(false)}
    if(templates)TemplateLibrary(token,groupId,data!!.getJSONArray("exercises").objects(),{templates=false},onAuthFailure)
    val e=editing
    val scheme=MaterialTheme.colorScheme
    val listState=androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(query,category,archived,data){listState.scrollToItem(0)}
    fun back(){
        if(busy)return
        if(editing!=null){editing=null;error=null}else onDismiss()
    }
    val add:(()->Unit)?=if(e!=null||data==null||archived)null else ({
        editing=JSONObject().put("id",UUID.randomUUID().toString()).put("revision",0)
            .put("name","").put("category",category.ifEmpty{"other"}).put("unit","kg").put("archived",false)
        error=null
    })
    val title=when{
        e==null->"Справочник упражнений"
        e.optString("name").isEmpty()->"Новое упражнение"
        else->"Изменить упражнение"
    }
    TrenFullScreen(title,busy,::back,e!=null){
        if(e!=null){
            key(e.getString("id")){
                var name by remember{mutableStateOf(e.optString("name"))}
                var cat by remember{mutableStateOf(e.optString("category"))}
                var unit by remember{mutableStateOf(e.optString("unit"))}
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom=14.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                    Text("Название",fontWeight=FontWeight.Medium)
                    ExerciseInput(name,"Название упражнения",!busy){if(it.length<=80)name=it}
                    CardChoice("Категория",exerciseCategories,cat,!busy){cat=it}
                    CardChoice("Единицы измерения",exerciseUnits,unit,!busy){unit=it}
                    ShellButton("Сохранить",{save(exerciseBody(e,name.trim(),cat,unit,e.optBoolean("archived")))},enabled=!busy&&name.isNotBlank(),primary=true)
                    error?.let{Text(it,color=scheme.error)}
                    if(e.optString("name").isNotEmpty())ShellButton(if(archived)"Восстановить" else "В архив",{confirm=e},enabled=!busy,danger=!archived)
                }
            }
        }else{
            TrenNavigationRow("Комплексы тренировок",{templates=true},enabled=!busy&&data!=null)
            val searchBackdrop=rememberLayerBackdrop()
            val theme=LocalTrenGlassTheme.current
            Box(Modifier.weight(1f).fillMaxWidth()){
            LazyColumn(Modifier.fillMaxSize().then(if(android.os.Build.VERSION.SDK_INT>=33)Modifier.layerBackdrop(searchBackdrop) else Modifier).background(theme.background),
                state=listState,contentPadding=PaddingValues(bottom=64.dp)){
                item{
                    TrenSegments(listOf("Активные","Архив"),if(archived)1 else 0,!busy){archived=it==1}
                    Spacer(Modifier.height(8.dp))
                    CardChoice("Категория",mapOf("" to "Все категории")+exerciseCategories,category,!busy){category=it}
                    if(error!=null){
                        Text(error.orEmpty(),color=scheme.error)
                        ShellButton("Повторить загрузку",{busy=true;error=null;scope.launch{load()}},enabled=!busy)
                    }
                    Text(when{
                        busy->"Загрузка…"
                        rows.isNotEmpty()->"Упражнений: "+rows.size
                        query.isNotBlank()||category.isNotEmpty()->"Ничего не найдено"
                        archived->"Архив пуст"
                        else->"Нет упражнений"
                    },Modifier.padding(horizontal=8.dp,vertical=8.dp),fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                }
                items(rows,key={it.getString("id")}){item->
                    val custom=item.optBoolean("custom")
                    val top=if(item===rows.first())20.dp else 0.dp
                    val bottom=if(item===rows.last())20.dp else 0.dp
                    Surface(color=scheme.surface,shape=RoundedCornerShape(top,top,bottom,bottom)){
                        Column{
                            Row(Modifier.fillMaxWidth().clickable(enabled=!busy){editing=item;error=null}
                                .padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                                    Text(item.optString("name"),fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp)
                                    Text(exerciseCategories[item.optString("category")].orEmpty()+" · "+exerciseUnits[item.optString("unit")].orEmpty()+(if(custom)" · Своё" else ""),fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                                }
                                Icon(painterResource(R.drawable.ic_chevron_right),"Изменить",Modifier.size(18.dp),tint=scheme.onSurfaceVariant)
                            }
                            if(item!==rows.last())HorizontalDivider(Modifier.padding(start=16.dp),thickness=.5.dp,color=LocalTrenGlassTheme.current.separator)
                        }
                    }
                }
            }
            CompositionLocalProvider(LocalTrenControlBackdrop provides searchBackdrop){
                Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().imePadding().padding(bottom=8.dp),
                    horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                    GlassSearch(query,{query=it},searchBackdrop,theme.copy(blur=24f,depth=0f),Modifier.weight(1f),placeholder="Поиск упражнения",enabled=!busy)
                    if(add!=null)TrenIconButton(R.drawable.ic_exercise_add,"Добавить упражнение",add,!busy)
                }
            }
            }
        }
        confirm?.let{item->
            DiaryDialog(onDismissRequest={confirm=null},title={Text(if(archived)"Восстановить упражнение?" else "Убрать в архив?")},
                text={Text(item.getString("name")+" · История упражнения сохраняется.")},
                confirmButton={ShellButton("Подтвердить",{confirm=null;save(exerciseBody(item,item.getString("name"),item.getString("category"),item.getString("unit"),!item.getBoolean("archived")))},primary=true)},
                dismissButton={ShellButton("Отмена",{confirm=null})})
        }
    }
}

@Composable
private fun ExerciseInput(value:String,hint:String,enabled:Boolean,change:(String)->Unit){
    TrenFormField(value,change,enabled=enabled,modifier=Modifier.fillMaxWidth(),placeholder={Text(hint)},singleLine=true)
}

private fun exerciseBody(item:JSONObject,name:String,category:String,unit:String,archived:Boolean)=JSONObject()
    .put("id",item.getString("id")).put("revision",item.getInt("revision")).put("name",name).put("category",category).put("unit",unit).put("archived",archived)
