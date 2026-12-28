@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package consumer

import kotlinx.cinterop.*
import platform.windows.*

fun main() {
    // The default narrow argv loses paths outside the system code page.
    val args = memScoped {
        val count = alloc<IntVar>()
        val command = checkNotNull(GetCommandLineW()).toKString()
        val parsed = checkNotNull(CommandLineToArgvW(command, count.ptr))
        try { Array(count.value - 1) { checkNotNull(parsed[it + 1]).toKString() } }
        finally { LocalFree(parsed) }
    }
    runCheck(args)
}
