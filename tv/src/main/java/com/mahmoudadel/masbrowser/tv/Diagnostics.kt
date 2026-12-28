package com.mahmoudadel.masbrowser.tv

/** What the TV shows while it serves the control port: did anything actually arrive? */
object Diagnostics {
    @Volatile
    var serverState: String = "لسه مفتحش"

    @Volatile
    var requests: Int = 0

    @Volatile
    var lastPath: String = ""

    @Volatile
    var lastCode: Int = 0

    @Volatile
    var lastFrom: String = ""

    @Volatile
    var lastAt: Long = 0L

    fun record(path: String, code: Int, from: String) {
        requests++
        lastPath = path
        lastCode = code
        lastFrom = from
        lastAt = System.currentTimeMillis()
    }

    fun line(port: Int, clients: List<Pair<String, Long>>): String {
        val head = "التحكم: " + serverState + " · بورت " + port
        val who = if (clients.isEmpty()) {
            "مفيش جهاز متصل"
        } else {
            clients.joinToString("، ") { client -> client.first + " (قبل " + client.second + " ث)" }
        }
        if (requests == 0) {
            return head + "\n" + who + " · مفيش طلبات لسه — اتأكد إن الموبايل على نفس الشبكة"
        }
        val age = ((System.currentTimeMillis() - lastAt) / 1000L).toInt()
        return head + "\n" + who + " · طلبات: " + requests + " · آخر: " + lastPath + " → " + lastCode + " · قبل " + age + " ث"
    }
}
