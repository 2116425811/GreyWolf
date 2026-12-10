package androidx.compose.runtime

import kotlin.reflect.KProperty

interface MutableState<T> {
    var value: T
}

fun <T> mutableStateOf(value: T): MutableState<T> = object : MutableState<T> {
    override var value: T = value
}

operator fun <T> MutableState<T>.getValue(thisRef: Any?, property: KProperty<*>): T = value

operator fun <T> MutableState<T>.setValue(thisRef: Any?, property: KProperty<*>, newValue: T) {
    value = newValue
}

fun <T> mutableStateListOf(): MutableList<T> = ArrayList()
