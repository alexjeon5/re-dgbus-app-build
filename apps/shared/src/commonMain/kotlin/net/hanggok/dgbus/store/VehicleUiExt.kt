package net.hanggok.dgbus.store

/** Age of the newest GPS fix in seconds (KST `gpsTm` "HHMMSS" against [nowMs]); null for stop-level or unknown. STUB. */
fun VehicleUi.ageSec(nowMs: Long): Int? = null

/** Fix class (web `freshness`): <=10 s Live, <=30 s Delayed, else Lost; StopLevel when the position is the last stop. STUB. */
fun VehicleUi.freshness(nowMs: Long): Freshness = if (basis == PositionBasis.StopLevel) Freshness.StopLevel else Freshness.Live

/** Map label "{vhcNo2||vhcNo}{ 저상}". STUB. */
fun VehicleUi.markerLabel(): String = plate
