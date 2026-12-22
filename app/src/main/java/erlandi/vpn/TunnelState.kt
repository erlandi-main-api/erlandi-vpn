package erlandi.vpn

/**
 * State machine murni start/stop tunnel (diuji di JVM).
 *
 * Aturan akar anti-loop:
 * - Stop manual adalah FINAL: wantRunning=false, manualStop=true, dan
 *   generation naik sehingga semua thread reconnect/health lama yang
 *   masih tidur/probe menjadi basi dan tidak boleh menghidupkan tunnel.
 * - Auto-reconnect hanya boleh jalan bila wantRunning && !manualStop
 *   DAN generation-nya masih sama dengan generation saat ia dijadwalkan.
 * - Boot hanya start bila startOnBoot aktif DAN tidak ada stop manual.
 * - Restart sticky dari sistem (intent null) hanya menghidupkan lagi
 *   bila wantRunning && !manualStop.
 */
data class TunnelState(
    val wantRunning: Boolean = false,
    val manualStop: Boolean = false,
    val generation: Int = 0
)

object TunnelStateLogic {
    fun onManualStart(s: TunnelState): TunnelState =
        TunnelState(wantRunning = true, manualStop = false, generation = s.generation + 1)

    fun onManualStop(s: TunnelState): TunnelState =
        TunnelState(wantRunning = false, manualStop = true, generation = s.generation + 1)

    /** Revoke sistem diperlakukan seperti stop final, bukan putus sesaat. */
    fun onRevoke(s: TunnelState): TunnelState = onManualStop(s)

    fun canReconnect(s: TunnelState, scheduledGeneration: Int): Boolean =
        s.wantRunning && !s.manualStop && scheduledGeneration == s.generation

    fun shouldStartOnBoot(s: TunnelState, startOnBoot: Boolean): Boolean =
        startOnBoot && !s.manualStop

    fun shouldRestartSticky(s: TunnelState): Boolean =
        s.wantRunning && !s.manualStop
}
