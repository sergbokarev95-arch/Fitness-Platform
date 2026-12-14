package ru.trenday.app

/** No technical login UI before the encrypted session has been checked. */
internal enum class SessionEntry {
    LOADING, CONTENT, RETRY, LOGIN;
    companion object {
        fun resolve(initialized:Boolean,accountPresent:Boolean,tokenPresent:Boolean,busy:Boolean):SessionEntry =
            when {
                accountPresent && tokenPresent -> CONTENT
                !initialized || tokenPresent && busy -> LOADING
                tokenPresent -> RETRY
                else -> LOGIN
            }
    }
}
