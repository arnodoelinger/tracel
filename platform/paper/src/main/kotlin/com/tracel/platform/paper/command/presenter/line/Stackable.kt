package com.tracel.platform.paper.command.presenter.line

/**
 * The part of a line that decides which stack it falls into.
 */
internal interface Stackable {
    val millis: Long
    val key: Any
    val visit: Long?
    val counted: Boolean
    val pairs: Boolean
}
