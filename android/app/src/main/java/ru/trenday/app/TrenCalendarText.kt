package ru.trenday.app
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object TrenCalendarText {
    private val ru=Locale.forLanguageTag("ru-RU")
    private val short=DateTimeFormatter.ofPattern("d MMM",ru)
    private val long=DateTimeFormatter.ofPattern("EEEE, d MMMM",ru)
    fun week(start:LocalDate):String = start.format(short)+" — "+start.plusDays(6).format(short)+" "+start.plusDays(6).year+" г."
    fun day(date:LocalDate):String=date.format(long)
    fun shortDay(date:LocalDate):String=listOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс")[date.dayOfWeek.value-1]
    fun validTime(value:String)=Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]").matches(value)
    fun slotCount(n:Int):String {
        val word=when{n%100 in 11..14->"вариантов";n%10==1->"вариант";n%10 in 2..4->"варианта";else->"вариантов"}
        return "$n $word начала"
    }
}
