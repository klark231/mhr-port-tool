package io.github.klark231.mhrport

import android.content.Context

/** The core's messages: a key (a string resource's name, kept by res/raw/keep.xml) and its arguments */
class Msg(val key: String, val args: Array<out Any?> = emptyArray()) {
    fun text(ctx: Context): String {
        val id = ctx.resources.getIdentifier(key, "string", ctx.packageName)
        if (id == 0) return if (args.isEmpty()) key else "$key ${args.joinToString(", ")}"
        return try {
            ctx.getString(id, *args)
        } catch (e: java.util.IllegalFormatException) {
            ctx.getString(id)
        }
    }
}
