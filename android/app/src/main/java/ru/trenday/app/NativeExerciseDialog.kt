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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
        error=(e as? NativeFailure)?.detail?.takeIf{it.isNotBlank()}?:"Не удалось выполнить операцию. Обнови справочник."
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
            try{data=withContext(Dispatchers.IO){NativeApi.saveExercise(token,groupId,body)};editing=null}
            catch(e:CancellationException){throw e}
            catch(e:Exception){failure(e)}
            finally{busy=false}
        }
    }
    val rows=data?.optJSONArray("exercises")?.objects().orEmpty().filter{
        it.optBoolean("archived")==archived&&(category.isEmpty()||it.optString("category")==category)&&it.optString("name").contains(query.trim(),ignoreCase=true)
    }
    Dialog(onDismissRequest={if(!busy)onDismiss()},properties=DialogProperties(usePlatformDefaultWidth=false,dismissOnBackPress=!busy,dismissOnClickOutside=false)){
        TrenPopupWindowEffects(blur=false)
        Surface(color=MaterialTheme.colorScheme.background,modifier=Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text("Справочник упражнений",fontSize=20.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                    TrenTextButton(onClick=onDismiss,enabled=!busy){Text("Готово")}
                }
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                val e=editing
                if(e!=null){
                    key(e.optString("id"),e.optInt("revision")){
                        var name by remember{mutableStateOf(e.optString("name"))}
                        var cat by remember{mutableStateOf(e.optString("category"))}
                        var unit by remember{mutableStateOf(e.optString("unit"))}
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                            Text(if(e.optInt("revision")==0)"Новое упражнение" else "Редактирование",fontWeight=FontWeight.Bold)
                            OutlinedTextField(name,{if(it.length<=80)name=it},label={Text("Название")},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth())
                            ExerciseChoice("Категория",exerciseCategories,cat,!busy){cat=it}
                            ExerciseChoice("Единицы",exerciseUnits,unit,!busy){unit=it}
                            ShellButton("Сохранить",{save(exerciseBody(e,name.trim(),cat,unit,e.optBoolean("archived")))},enabled=!busy&&name.isNotBlank(),primary=true)
                            ShellButton("Отмена",{editing=null;error=null},enabled=!busy)
                        }
                    }
                }else{
                    OutlinedTextField(query,{query=it},label={Text("Поиск упражнения")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    ExerciseChoice("Категория",mapOf("" to "Все категории")+exerciseCategories,category,!busy){category=it}
                    ShellButton("Добавить упражнение",{editing=JSONObject().put("id",UUID.randomUUID().toString()).put("revision",0).put("name","").put("category",category.ifEmpty{"other"}).put("unit","kg").put("archived",false);error=null},enabled=!busy&&data!=null,primary=true)
                    ShellButton(if(archived)"Активные упражнения" else "Архив упражнений",{archived=!archived},enabled=!busy)
                    Text("Упражнений: "+rows.size,fontSize=13.sp)
                    LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        items(rows,key={it.getString("id")}){item->
                            Surface(color=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(TrenDesignTokens.panelRadius.dp),modifier=Modifier.fillMaxWidth()){
                                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                                    Text(item.optString("name"),fontWeight=FontWeight.SemiBold)
                                    Text(exerciseCategories[item.optString("category")].orEmpty()+" · "+exerciseUnits[item.optString("unit")].orEmpty()+(if(item.optBoolean("custom"))" · Своё" else ""),fontSize=13.sp)
                                    if(item.optBoolean("custom")){
                                        ShellButton("Изменить",{editing=item;error=null},enabled=!busy)
                                        ShellButton(if(item.optBoolean("archived"))"Восстановить" else "В архив",{confirm=item},enabled=!busy)
                                    }
                                }
                            }
                        }
                    }
                    ShellButton("Обновить",{if(!busy){busy=true;error=null;scope.launch{load()}}},enabled=!busy)
                }
            }
        }
        confirm?.let{item->
            TrenPopupDialog(onDismissRequest={confirm=null},title={Text(if(item.optBoolean("archived"))"Восстановить упражнение?" else "Убрать в архив?")},
                text={Text("История упражнения сохраняется.")},
                confirmButton={TrenTextButton(onClick={confirm=null;save(exerciseBody(item,item.getString("name"),item.getString("category"),item.getString("unit"),!item.getBoolean("archived")))}){Text("Подтвердить")}},
                dismissButton={TrenTextButton(onClick={confirm=null}){Text("Отмена")}})
        }
    }
}
private fun exerciseBody(item:JSONObject,name:String,category:String,unit:String,archived:Boolean)=JSONObject()
    .put("id",item.getString("id")).put("revision",item.getInt("revision")).put("name",name).put("category",category).put("unit",unit).put("archived",archived)

@Composable
private fun ExerciseChoice(title:String,options:Map<String,String>,value:String,enabled:Boolean,onChange:(String)->Unit){
    var expanded by remember{mutableStateOf(false)}
    Text(title,fontSize=13.sp)
    Box{
        ShellButton(options[value]?:"Не выбрано",{expanded=true},enabled=enabled)
        DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}){
            options.forEach{(key,label)->DropdownMenuItem(text={Text(label)},onClick={expanded=false;onChange(key)})}
        }
    }
}
