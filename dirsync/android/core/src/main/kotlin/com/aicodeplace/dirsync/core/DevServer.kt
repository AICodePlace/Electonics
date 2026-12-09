package com.aicodeplace.dirsync.core

import java.io.File

/** Runs the phone-side server on a PC, for testing: `./gradlew :core:run --args="<root> <token> [port]"`. */
fun main(args: Array<String>) {
    require(args.size >= 2) { "usage: <root folder> <token> [port]" }
    val server = SyncServer(File(args[0]), { args[1] }, "dev-server", listener = object : SyncServer.Listener {
        override fun onLog(line: String) = println(line)
    })
    val port = args.getOrNull(2)?.toInt() ?: DEFAULT_PORT
    server.start(port)
    println("DirSync dev server on 127.0.0.1:$port serving ${File(args[0]).canonicalPath}")
    Thread.currentThread().join()
}
