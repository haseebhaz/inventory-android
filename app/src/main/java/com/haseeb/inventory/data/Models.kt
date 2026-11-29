package com.haseeb.inventory.data

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class Product(
    val id: Int, val name: String, val displayName: String, val code: String, val barcode: String,
    val uomId: Int, val uom: String, val categId: Int?, val categName: String, val tracking: String,
)

data class Move(
    val id: Int, val pickingId: Int, val productId: Int, val demand: Double,
    val quantity: Double, val uom: String, val state: String,
)

/** One product inside one transfer (moves of the same product aggregated). */
data class Line(
    val product: Product, val department: String, val requested: Double, val issued: Double,
    val moves: List<Move>,
) {
    val productId get() = product.id
    val openDemand get() = moves.filter { it.state !in listOf("done", "cancel") }.sumOf { it.demand }
}

data class Picking(
    val id: Int, val name: String, val origin: String, val state: String,
    val scheduledUtc: String, val dateDoneUtc: String, val createUtc: String, val note: String,
    val locationId: Int, val locationDestId: Int, val backorderId: Int?,
    val outletId: Int?, val outletName: String, val ref: String, val run: Int?, val sentAtUtc: String?,
    val lines: List<Line>,
) {
    val isSent get() = sentAtUtc != null
    /** Draft + sent by the shop, not yet accepted by the store (shows as NEW). */
    val isNew get() = state == "draft" && isSent
    val isOpen get() = state in StockService.OPEN_STATES
    val noRequest get() = note.contains(StockService.NO_REQUEST_NOTE)
    val requestedTotal get() = lines.sumOf { it.requested }
}

/** Status label the shop sees. */
fun Picking.shopStatus(): String = when {
    state == "draft" && isSent -> "Sent - waiting store"
    state == "draft" -> "Draft"
    state in StockService.OPEN_STATES -> if (backorderId != null) "Balance pending" else "Accepted by store"
    state == "done" -> "Issued"
    state == "cancel" -> "Cancelled"
    else -> state
}

fun Picking.receiptStatus(): String = when (state) {
    "done" -> "Received"; "cancel" -> "Cancelled"; "draft" -> "Draft"; else -> "Pending"
}

/** A shop request = original transfer + all its backorders (one per extra trip). */
data class Chain(val root: Picking, val pickings: List<Picking>) {
    fun tripOf(pickingId: Int) = pickings.indexOfFirst { it.id == pickingId } + 1
}

/** Shortage / requested-vs-delivered line. */
data class ShortLine(
    val product: Product, val department: String, val requested: Double, val delivered: Double,
    val received: Double, val toDeliver: Double, val short: Double,
) { val transit get() = (delivered - received).coerceAtLeast(0.0) }

data class ShortRequest(
    val outletId: Int, val outlet: String, val requestRef: String, val requiredUtc: String,
    val state: String, val trips: List<String>, val lines: List<ShortLine>,
)

data class TodoLine(val product: Product, val department: String, val qty: Double)

// ---------------------------------------------------------------- date helpers
object Dates {
    private val ODOO = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val SHOW = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm")
    private val SHOW_D = DateTimeFormatter.ofPattern("dd-MM-yyyy")
    private val zone get() = ZoneId.systemDefault()

    fun nowUtc(): String = LocalDateTime.now(ZoneOffset.UTC).format(ODOO)
    fun toLocal(s: String?): ZonedDateTime? = try {
        if (s.isNullOrBlank()) null else LocalDateTime.parse(s, ODOO).atZone(ZoneOffset.UTC).withZoneSameInstant(zone)
    } catch (e: Exception) { null }

    /** local date -> UTC string of start / end of that day */
    fun dayUtc(d: LocalDate, end: Boolean = false): String =
        (if (end) d.atTime(LocalTime.of(23, 59, 59)) else d.atStartOfDay()).atZone(zone)
            .withZoneSameInstant(ZoneOffset.UTC).format(ODOO)

    /** required date -> scheduled_date stored on the request (local 06:00) */
    fun requiredUtc(d: LocalDate): String = d.atTime(6, 0).atZone(zone).withZoneSameInstant(ZoneOffset.UTC).format(ODOO)

    fun fmt(s: String?, withTime: Boolean = true) = toLocal(s)?.format(if (withTime) SHOW else SHOW_D) ?: ""
    fun fmtDate(d: LocalDate): String = d.format(SHOW_D)
    fun localDate(s: String?): LocalDate? = toLocal(s)?.toLocalDate()

    private fun cutoff(cfg: AppConfig): LocalTime = try {
        val (h, m) = cfg.cutoffTime.split(":").map { it.trim().toInt() }; LocalTime.of(h, m)
    } catch (e: Exception) { LocalTime.of(21, 0) }

    /** Before cut-off -> tomorrow, after -> day after tomorrow. Returns (date, afterCutoff). */
    fun defaultRequired(cfg: AppConfig): Pair<LocalDate, Boolean> {
        val now = LocalDateTime.now()
        val after = !now.toLocalTime().isBefore(cutoff(cfg))
        return now.toLocalDate().plusDays(if (after) 2 else 1) to after
    }

    /** Sent (or created) after the cut-off of the evening before the required date. */
    fun isLate(cfg: AppConfig, sentUtc: String?, requiredUtc: String?): Boolean {
        val c = toLocal(sentUtc) ?: return false
        val r = toLocal(requiredUtc) ?: return false
        val limit = r.toLocalDate().minusDays(1).atTime(cutoff(cfg)).atZone(zone)
        return c.isAfter(limit)
    }
}

fun fmtQty(q: Double): String {
    val r = Math.round(q * 1000.0) / 1000.0
    return if (r == Math.floor(r)) r.toLong().toString() else String.format(java.util.Locale.US, "%.3f", r).trimEnd('0').trimEnd('.')
}
