package com.example.measureapp.engine.perception

/**
 * Bytes allocated by the current thread while running [block]. Unit tests compile against
 * android.jar, which lacks java.lang.management, so the HotSpot ThreadMXBean is reached by
 * reflection at runtime (the tests run on a desktop JVM).
 */
fun allocatedBytes(block: () -> Unit): Long {
    val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
    val read = Class.forName("com.sun.management.ThreadMXBean")
        .getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
    val id = Thread.currentThread().id
    val before = read.invoke(bean, id) as Long
    block()
    return (read.invoke(bean, id) as Long) - before
}
