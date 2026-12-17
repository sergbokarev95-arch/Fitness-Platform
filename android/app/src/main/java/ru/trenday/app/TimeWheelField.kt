package ru.trenday.app

import android.view.ContextThemeWrapper
import android.view.HapticFeedbackConstants
import android.widget.NumberPicker
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.util.Locale

/** Keep wheel edits local until confirmed, including when nested in a day draft. */
@Composable
internal fun TimeWheelField(value:String,onChange:(String)->Unit,label:String,enabled:Boolean,modifier:Modifier){
    var open by remember { mutableStateOf(false) }
    TrenGlassAction(onClick={open=true},modifier=modifier,enabled=enabled,contentPadding=PaddingValues(6.dp)){
        Column(horizontalAlignment=Alignment.CenterHorizontally){
            Text(label,color=LocalTrenGlassTheme.current.muted)
            Text(value)
        }
    }
    if(!open || !enabled)return
    var hours by remember(value){mutableIntStateOf(value.substringBefore(':').toIntOrNull()?:0)}
    var minutes by remember(value){mutableIntStateOf(value.substringAfter(':').toIntOrNull()?:0)}
    TrenPopupDialog(onDismissRequest={open=false},title={Text("Время · $label")},
        text={
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Wheel(hours,23,"Часы",Modifier.weight(1f)){hours=it}
                Text(":")
                Wheel(minutes,59,"Минуты",Modifier.weight(1f)){minutes=it}
            }
        },
        confirmButton={
            Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)){
                ShellButton("Готово",{
                    open=false
                    onChange(String.format(Locale.ROOT,"%02d:%02d",hours,minutes))
                },primary=true)
                ShellButton("Отмена",{open=false},danger=true)
            }
        })
}

@Composable
private fun Wheel(initial:Int,last:Int,label:String,modifier:Modifier,onStep:(Int)->Unit){
    val dark=LocalTrenGlassTheme.current.dark
    val change by rememberUpdatedState(onStep)
    key(dark){
        AndroidView(modifier=modifier.height(156.dp),factory={context->
            val style=if(dark)android.R.style.Theme_Material else android.R.style.Theme_Material_Light
            NumberPicker(ContextThemeWrapper(context,style)).apply{
                contentDescription=label
                descendantFocusability=android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                minValue=0
                maxValue=last
                wrapSelectorWheel=true
                displayedValues=Array(last+1){it.toString().padStart(2,'0')}
                value=initial
                setOnValueChangedListener{picker,_,next->
                    picker.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    change(next)
                }
            }
        })
    }
}
