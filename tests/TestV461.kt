package erlandi.vpn
fun check(name: String, cond: Boolean) {
    println((if (cond) "PASS " else "FAIL ") + name)
    if (!cond) kotlin.system.exitProcess(1)
}
fun main() {
    // Judul kartu screenshot Master: nama profil IP:port
    check("nama ip:port sensor penuh",
        LogLogic.displayName("220.85.242.211:40081", true) == "***.***.***.***:40081")
    check("nama ip:port off utuh",
        LogLogic.displayName("220.85.242.211:40081", false) == "220.85.242.211:40081")
    check("nama campuran",
        LogLogic.displayName("SG 220.85.242.211 cepat", true) == "SG ***.***.***.*** cepat")
    check("nama tanpa ip tetap",
        LogLogic.displayName("Server SG 01", true) == "Server SG 01")
    check("hostport sensor penuh",
        LogLogic.displayHostPort("220.85.242.211", 40081, true) == "***.***.***.***:40081")
    check("exit ip sensor penuh", LogLogic.censorIp("45.6.7.8") == "***.***.***.***")
    check("ipv6 sensor penuh", LogLogic.censorIp("2001:db8::1") == "***:***:…:***")
    check("hostname tetap", LogLogic.displayHost("sg.example.com", true) == "sg.example.com")
    val log = "[Uji] 220.85.242.211:40081 exit 45.6.7.8 nama 220.85.242.212:40082"
    val cens = LogLogic.censorText(log, true)
    check("log semua ip sensor", !cens.contains("220.85") && !cens.contains("45.6") &&
        cens == "[Uji] ***.***.***.***:40081 exit ***.***.***.*** nama ***.***.***.***:40082")
    // Edit aman: simpan tanpa ubah tidak menimpa data asli
    check("edit nama tanpa ubah = asli",
        LogLogic.resolveEdited("220.85.242.211:40081", "***.***.***.***:40081",
            "***.***.***.***:40081") == "220.85.242.211:40081")
    check("edit host tanpa ubah = asli",
        LogLogic.resolveEdited("220.85.242.211", "***.***.***.***",
            "***.***.***.***") == "220.85.242.211")
    check("edit nama diubah dipakai",
        LogLogic.resolveEdited("220.85.242.211:40081", "***.***.***.***:40081",
            "Server Baru") == "Server Baru")
    check("edit host diubah dipakai",
        LogLogic.resolveEdited("1.2.3.4", "***.***.***.***", "5.6.7.8") == "5.6.7.8")
    println("ALL_V461_TESTS_PASS")
}
