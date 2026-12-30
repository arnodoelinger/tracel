package com.tracel.api.world


/**
 * A namespaced name, e.g., `backpacks:backpack`. Addons name everything they add with one,
 * so two addons never fight over the same name.
 *
 * @property namespace whose name it is: lower case letters, digits, `_`, `.` and `-`.
 * @property value the name itself: the same characters and `/`.
 *
 * @throws IllegalArgumentException when either part has other characters or is empty.
 *
 * @since 1.0.x
 */
public data class NamespacedName(public val namespace: String, public val value: String) {
    init {
        require(NAMESPACE.matches(namespace)) { "Namespace \"$namespace\" must match ${NAMESPACE.pattern}." }
        require(VALUE.matches(value)) { "Value \"$value\" must match ${VALUE.pattern}." }
    }

    override fun toString(): String = "$namespace:$value"

    public companion object {
        private val NAMESPACE = Regex("[a-z0-9_.-]+")
        private val VALUE = Regex("[a-z0-9_./-]+")

        /**
         * Reads `namespace:value`, or answers `null` when [text] is not one.
         *
         * @param text the whole name; the namespace is required.
         */
        @JvmStatic
        public fun parse(text: String): NamespacedName? {
            val colon = text.indexOf(':')
            if (colon <= 0 || colon == text.lastIndex) return null
            return runCatching { NamespacedName(text.substring(0, colon), text.substring(colon + 1)) }.getOrNull()
        }
    }
}
