package erlandi.vpn
import java.io.File
fun check(name:String, cond:Boolean){ println((if(cond)"PASS " else "FAIL ")+name); if(!cond) kotlin.system.exitProcess(1) }
fun main(){
 val self="erlandi.vpn"
 // Migrasi mode kosong = global
 check("proxy-kosong-global", RoutingLogic.effectivePerAppMode("proxy",0)=="all")
 check("bypass-kosong-global", RoutingLogic.effectivePerAppMode("bypass",0)=="all")
 check("proxy-isi-tetap", RoutingLogic.effectivePerAppMode("proxy",2)=="proxy")
 check("bypass-isi-tetap", RoutingLogic.effectivePerAppMode("bypass",1)=="bypass")
 check("unknown-global", RoutingLogic.effectivePerAppMode("aneh",5)=="all")
 val g=RoutingLogic.perAppDecision("proxy",emptySet(),self)
 check("global-allowed-kosong", g.allowedApps.isEmpty())
 check("global-disallowed-self", g.disallowedApps==setOf(self) && g.selfMustBeDisallowed && g.allApps)
 val p=RoutingLogic.perAppDecision("proxy",setOf("com.a","com.b",self),self)
 check("proxy-allowed-tanpa-self", p.allowedApps==setOf("com.a","com.b") && p.disallowedApps.isEmpty() && !p.allApps)
 val b=RoutingLogic.perAppDecision("bypass",setOf("com.a"),self)
 check("bypass-disallowed-plus-self", b.disallowedApps==setOf("com.a",self) && b.allowedApps.isEmpty())
 val onlySelf=RoutingLogic.perAppDecision("proxy",setOf(self),self)
 check("proxy-hanya-self-global", onlySelf.effectiveMode=="all" && onlySelf.disallowedApps==setOf(self))
 for(d in listOf(g,p,b,onlySelf))
   check("tidak-campur-${d.effectiveMode}", d.allowedApps.isEmpty() || d.disallowedApps.isEmpty())
 check("plan-proxy-kosong-semua-app", RoutingLogic.plan(false,"proxy",false,true,0).allApps)
 check("plan-proxy-isi-bukan-semua", !RoutingLogic.plan(false,"proxy",false,true,2).allApps)
 check("health-bergerak-tidak-reconnect", !RoutingLogic.healthShouldReconnect(true,true))
 check("health-diam-reconnect", RoutingLogic.healthShouldReconnect(true,false))
 val svc=File("app/src/main/java/erlandi/vpn/SocksVpnService.kt").readText()
 check("builder-decision", svc.contains("Store.normalizePerApp(this)") && svc.contains("decision.allowedApps") && svc.contains("decision.disallowedApps"))
 check("global-gagal-tidak-hidup", svc.contains("selfMustBeDisallowed && !selfDisallowed") && svc.contains("tunnel tidak dihidupkan"))
 check("log-target-global", svc.contains("Semua app=\${decision.allApps}") && svc.contains("selfDisallowed=\$selfDisallowed"))
 check("probe-protect-tercatat", svc.contains("val protectedOk = protectSocket(socket)"))
 check("fd-nonblocking-tetap", svc.contains(".setBlocking(false)") && !svc.contains(".setBlocking(true)"))
 val store=File("app/src/main/java/erlandi/vpn/Store.kt").readText()
 check("migrasi-store", store.contains("fun normalizePerApp") && store.contains("stored != decision.effectiveMode"))
 val main=File("app/src/main/java/erlandi/vpn/MainActivity.kt").readText()
 check("ui-mode-efektif", main.contains("Mode efektif:") && main.contains("Pilih minimal satu aplikasi dulu"))
 println("ALL_V511_TESTS_PASS")
}
