package erlandi.vpn

fun check(label: String, cond: Boolean, detail: String) {
    println((if (cond) "PASS " else "FAIL ") + label + " :: " + detail)
    if (!cond) kotlin.system.exitProcess(1)
}

fun main() {
    // Empat format Master persis
    val master = """
        sock5s://1.2.3.4:1080
        5.6.7.8:1080
        sock5s://9.9.9.9:1080@username:pw
        10.0.0.1:3128@username:pw
    """.trimIndent()
    val r1 = BatchImport.parseBatch(master)
    check("master-4-format", r1.entries.size == 4 && r1.failures.isEmpty(), r1.entries.toString() + r1.failures)
    check("f1 sock5s://ip:port", r1.entries[0] == ParsedSocks("1.2.3.4", 1080), r1.entries[0].toString())
    check("f2 ip:port", r1.entries[1] == ParsedSocks("5.6.7.8", 1080), r1.entries[1].toString())
    check("f3 sock5s://ip:port@username:pw", r1.entries[2] == ParsedSocks("9.9.9.9", 1080, "username", "pw"), r1.entries[2].toString())
    check("f4 ip:port@username:pw", r1.entries[3] == ParsedSocks("10.0.0.1", 3128, "username", "pw"), r1.entries[3].toString())

    // Paste berulang ip:port
    val r2 = BatchImport.parseBatch("1.1.1.1:1080\n2.2.2.2:1080\n3.3.3.3:1080")
    check("paste ip:port berulang", r2.entries.size == 3 && r2.failures.isEmpty(), r2.entries.toString())

    // Varian tambahan
    val variants = """
        socks5://4.4.4.4:1080
        socks5://user2:pass2@6.6.6.6:1080
        7.7.7.7:1080:user3:pass3
        proxy.example.com:8080@user4:pass4
        8.8.4.4:1080, 8.8.8.8:53;9.9.9.10:1080

           11.11.11.11:1080
    """.trimIndent()
    val r3 = BatchImport.parseBatch(variants)
    check("varian", r3.entries.size == 8 && r3.failures.isEmpty(), r3.entries.toString() + r3.failures)
    check("varian socks5://user:pw@ip:port", r3.entries[1] == ParsedSocks("6.6.6.6", 1080, "user2", "pass2"), r3.entries[1].toString())
    check("varian ip:port:user:pw", r3.entries[2] == ParsedSocks("7.7.7.7", 1080, "user3", "pass3"), r3.entries[2].toString())
    check("varian hostname", r3.entries[3].host == "proxy.example.com" && r3.entries[3].user == "user4", r3.entries[3].toString())

    // Gagal + alasan
    val bad = "bukan-format\n1.2.3.4:99999\n1.2.3.4:0\n1.2.3.4:abc\nhttp://1.2.3.4:80"
    val r4 = BatchImport.parseBatch(bad)
    check("baris gagal terhitung", r4.entries.isEmpty() && r4.failures.size == 5, r4.failures.toString())
    r4.failures.forEach { println("  gagal: " + it.raw + " — " + it.reason) }

    // Duplikat host:port+username
    val plan = BatchImport.planImport(
        BatchImport.parseBatch("1.2.3.4:1080@u:p\n1.2.3.4:1080@u:p\n1.2.3.4:1080@lain:p\n5.5.5.5:1080").entries,
        setOf("5.5.5.5:1080@")
    )
    check("duplikat dilewati", plan.toAdd.size == 2 && plan.duplicates.size == 2, plan.toString())

    println("ALL_PARSER_TESTS_PASS")
}
// matriks type x pemisah diuji di main2 lewat TestBatch2
