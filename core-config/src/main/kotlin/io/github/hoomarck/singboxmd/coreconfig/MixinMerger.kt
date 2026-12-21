package io.github.hoomarck.singboxmd.coreconfig

import kotlinx.serialization.json.JsonObject

/**
 * Pure port of MixinService parsing and RuntimeConfigBuilder.ApplyMixin.
 *
 * Mixin files are JSONC: // and block comments plus trailing commas are
 * accepted outside strings. Pre-Mixin overwrites scalars and inserts at the
 * front; post-Mixin only fills missing scalars and appends.
 */
object MixinMerger {
    const val PRE_FILE_NAME: String = "mixin_pre.json"
    const val POST_FILE_NAME: String = "mixin_post.json"

    /**
     * Parses a Mixin document. Blank text is an empty object. A non-object root
     * or invalid JSON raises [ConfigSyntaxException].
     */
    @JvmStatic
    fun parse(text: String, source: String = "mixin"): JsonObject = parseJsonObject(text, source, allowEmpty = true)

    /**
     * Returns a deep-merged copy of [target] with [mixin] applied. The original
     * JsonObject instances are never mutated. Returned change count is exposed
     * through [mergeWithCount].
     */
    @JvmStatic
    fun merge(target: JsonObject, mixin: JsonObject, prepend: Boolean): JsonObject =
        mergeWithCount(target, mixin, prepend).first

    @JvmStatic
    fun mergeWithCount(target: JsonObject, mixin: JsonObject, prepend: Boolean): Pair<JsonObject, Int> {
        val mutableTarget = target.toJValue() as JObject
        val mutableMixin = mixin.toJValue() as JObject
        val changes = apply(mutableTarget, mutableMixin, prepend)
        return (mutableTarget.toJsonElement() as JsonObject) to changes
    }

    /** Applies [mixin] to the internal mutable tree; returns Windows change count. */
    internal fun apply(target: JObject, mixin: JObject, prepend: Boolean): Int {
        var changes = 0
        for ((key, mixinValue) in mixin.entries.toList()) {
            if (mixinValue is JNull) continue
            val targetValue = target[key]
            when (mixinValue) {
                is JObject -> {
                    if (targetValue is JObject) {
                        changes += apply(targetValue, mixinValue, prepend)
                    } else {
                        target[key] = mixinValue.deepCopy()
                        changes++
                    }
                }

                is JArray -> changes += mergeArray(target, key, mixinValue, prepend)
                else -> {
                    // Scalars: pre overwrites; post writes only when the target is absent/null.
                    if (prepend || targetValue == null || targetValue is JNull) {
                        if (targetValue != mixinValue) {
                            target[key] = mixinValue.deepCopy()
                            changes++
                        }
                    }
                }
            }
        }
        return changes
    }

    private fun mergeArray(target: JObject, key: String, mixinArray: JArray, prepend: Boolean): Int {
        val targetValue = target[key]
        if (targetValue !is JArray) {
            target[key] = mixinArray.deepCopy()
            return mixinArray.items.size
        }

        val isTagged = mixinArray.items.isNotEmpty() && mixinArray.items.all { item ->
            item is JObject && item.stringAt("tag") != null
        }
        if (isTagged) {
            for (node in mixinArray.items) {
                val source = node as JObject
                val tag = source.stringAt("tag")!!
                val index = targetValue.items.indexOfFirst { existing ->
                    existing is JObject && existing.stringAt("tag") == tag
                }
                when {
                    index >= 0 -> targetValue.items[index] = source.deepCopy()
                    prepend -> targetValue.items.add(0, source.deepCopy())
                    else -> targetValue.items.add(source.deepCopy())
                }
            }
            return mixinArray.items.size
        }

        if (prepend) {
            mixinArray.items.forEachIndexed { index, node -> targetValue.items.add(index, node.deepCopy()) }
        } else {
            mixinArray.items.forEach { node -> targetValue.items.add(node.deepCopy()) }
        }
        return mixinArray.items.size
    }
}
