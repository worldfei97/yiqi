package io.github.wufei.yiqi.server

import java.util.concurrent.CountDownLatch

fun main() {
    val config = ServerConfig.fromEnv()
    val server = YiqiServer(config).start()
    val latch = CountDownLatch(1)

    Runtime.getRuntime().addShutdownHook(Thread {
        try {
            server.stop()
        } finally {
            latch.countDown()
        }
    })

    println("yiqi-sync listening on http://${config.host}:${server.port} (dataDir=${config.dataDir.toAbsolutePath()})")
    latch.await()
}
