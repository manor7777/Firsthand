package app.firsthand.ui
/** TEMP: parts switched off for a test run. */
val DiagOff: String by lazy { runCatching { Runtime.getRuntime().exec(arrayOf("getprop", "debug.firsthand.off")).inputStream.bufferedReader().readText().trim() }.getOrDefault("") }
