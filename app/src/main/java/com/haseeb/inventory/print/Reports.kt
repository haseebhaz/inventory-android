package com.haseeb.inventory.print

import com.haseeb.inventory.data.Chain
import com.haseeb.inventory.data.Dates
import com.haseeb.inventory.data.Picking
import com.haseeb.inventory.data.Product
import com.haseeb.inventory.data.ShortRequest
import com.haseeb.inventory.data.StockService
import com.haseeb.inventory.data.fmtQty
import java.time.LocalDate

/** Printable report model: rendered to A4/80mm HTML (Android print / PDF) or ESC/POS (Bluetooth). */
data class Col(val label: String, val right: Boolean = false, val a4Only: Boolean = false, val weight: Int = 1)

data class Section(
    val heading: String, val cols: List<Col>, val rows: List<List<String>>,
    val total: List<String>? = null, val pageBreak: Boolean = false, val meta: List<String> = emptyList(),
)

data class Report(
    val title: String, val meta: List<Pair<String, String>>, val sections: List<Section>,
    val company: String = "", val signatures: List<String> = emptyList(), val footer: String = "",
    /** 80mm: cut after each section (one slip per shop / department) */
    val cutEachSection: Boolean = false,
)

private val Q = { d: Double -> fmtQty(d) }
private fun period(a: LocalDate, b: LocalDate) = if (a == b) Dates.fmtDate(a) else "${Dates.fmtDate(a)} to ${Dates.fmtDate(b)}"
private fun now() = Dates.fmt(Dates.nowUtc())

object Reports {
    private val itemCols = listOf(Col("Code", a4Only = true), Col("Product", weight = 4), Col("UoM", a4Only = true))
    private fun item(p: Product) = listOf(p.code, p.displayName.removePrefix("[${p.code}] "), p.uom)

    /** Request slip (outlet) - before or after sending. */
    fun requestSlip(company: String, shop: String, required: LocalDate, lines: List<Pair<Product, Double>>,
                    ref: String?, status: String, note: String) = Report(
        "STOCK REQUEST",
        listOfNotNull("Shop" to shop, "Required" to Dates.fmtDate(required), "Request" to (ref ?: "-"),
            "Status" to status, "Printed" to now(), if (note.isNotBlank()) "Note" to note else null),
        listOf(Section("", itemCols + Col("Qty", true), lines.map { (p, q) -> item(p) + Q(q) },
            total = listOf("", "Items: ${lines.size}", "", Q(lines.sumOf { it.second })))),
        company, listOf("Requested by"))

    /** Production sheet: A4 = page per department, a column per shop + TOTAL. 80mm = slip per department. */
    fun production(company: String, reqs: List<Picking>, from: LocalDate, to: LocalDate, departments: Set<String>?, a4: Boolean): Report {
        val shops = reqs.mapNotNull { it.outletName.takeIf { n -> n.isNotEmpty() } }.distinct().sorted()
        val byDept = reqs.flatMap { p -> p.lines.map { p to it } }.filter { (_, l) -> l.openDemand > 0 }
            .filter { departments == null || it.second.department in departments }.groupBy { it.second.department }.toSortedMap()
        val sections = byDept.map { (dept, items) ->
            val prods = items.groupBy { it.second.productId }
            val rows = prods.values.map { list ->
                val p = list.first().second.product
                val perShop = shops.map { s -> list.filter { it.first.outletName == s }.sumOf { it.second.openDemand } }
                Triple(p, perShop, perShop.sum())
            }.sortedWith(compareBy({ it.first.code }, { it.first.name }))
            if (a4) Section(dept, itemCols + shops.map { Col(it, true) } + Col("TOTAL", true),
                rows.map { (p, ps, t) -> item(p) + ps.map { if (it == 0.0) "" else Q(it) } + Q(t) },
                total = listOf("", "TOTAL", "") + shops.map { s -> Q(rows.sumOf { it.second[shops.indexOf(s)] }) } + Q(rows.sumOf { it.third }),
                pageBreak = true)
            else Section(dept, itemCols + Col("Qty", true), rows.map { (p, _, t) -> item(p) + Q(t) },
                total = listOf("", "TOTAL", "", Q(rows.sumOf { it.third })))
        }
        return Report("PRODUCTION SHEET", listOf("Required" to period(from, to), "Shops" to shops.size.toString(), "Printed" to now()),
            sections, company, cutEachSection = true)
    }

    /** Delivery slip for the driver (one shop, one trip). */
    fun deliverySlip(company: String, issued: Picking, requestRef: String, trip: Int, run: Int) = Report(
        "DELIVERY NOTE",
        listOf("Shop" to issued.outletName, "Request" to requestRef, "Issue" to issued.name,
            "Vehicle run" to run.toString(), "Trip" to trip.toString(), "Issued" to Dates.fmt(issued.dateDoneUtc.ifEmpty { Dates.nowUtc() })),
        listOf(Section("", itemCols + Col("Qty", true), issued.lines.filter { it.issued > 0 }.map { item(it.product) + Q(it.issued) },
            total = listOf("", "Items: ${issued.lines.count { it.issued > 0 }}", "", Q(issued.lines.sumOf { it.issued })))),
        company, listOf("Store", "Driver", "Received by"))

    /** Total-wise or shop-wise requests (issue = false) or requested vs issued (issue = true). */
    fun requests(company: String, data: List<ShortRequest>, from: LocalDate, to: LocalDate, shopWise: Boolean, issue: Boolean): Report {
        val cols = itemCols + if (issue) listOf(Col("Req", true), Col("Issued", true), Col("Diff", true)) else listOf(Col("Qty", true))
        fun rowsOf(list: List<ShortRequest>): List<List<String>> =
            list.flatMap { it.lines }.groupBy { it.product.id }.values.map { ls ->
                val r = ls.sumOf { it.requested }; val d = ls.sumOf { it.delivered }
                item(ls.first().product) + if (issue) listOf(Q(r), Q(d), Q(d - r)) else listOf(Q(r))
            }.sortedBy { it[1] }
        val sections = if (shopWise) data.groupBy { it.outlet }.toSortedMap().map { (shop, l) -> Section(shop, cols, rowsOf(l), pageBreak = false) }
        else listOf(Section("All shops", cols, rowsOf(data)))
        return Report(if (issue) "ISSUE: REQUESTED vs ISSUED" else "REQUESTS - ${if (shopWise) "SHOP-WISE" else "TOTAL"}",
            listOf("Required" to period(from, to), "Printed" to now()), sections, company, cutEachSection = shopWise)
    }

    /** Product x shop matrix (A4). */
    fun matrix(company: String, data: List<ShortRequest>, from: LocalDate, to: LocalDate): Report {
        val shops = data.map { it.outlet }.distinct().sorted()
        val rows = data.flatMap { r -> r.lines.map { r.outlet to it } }.groupBy { it.second.product.id }.values.map { ls ->
            val per = shops.map { s -> ls.filter { it.first == s }.sumOf { it.second.requested } }
            item(ls.first().second.product) + per.map { if (it == 0.0) "" else Q(it) } + Q(per.sum())
        }.sortedBy { it[1] }
        return Report("REQUESTS - PRODUCT x SHOP", listOf("Required" to period(from, to), "Printed" to now()),
            listOf(Section("", itemCols + shops.map { Col(it, true) } + Col("TOTAL", true), rows)), company)
    }

    fun dispatch(company: String, stops: List<StockService.DispatchStop>, date: LocalDate, run: Int, driver: String, vehicle: String) = Report(
        "DRIVER DISPATCH NOTE",
        listOfNotNull("Date" to Dates.fmtDate(date), "Vehicle run" to run.toString(),
            driver.takeIf { it.isNotBlank() }?.let { "Driver" to it }, vehicle.takeIf { it.isNotBlank() }?.let { "Vehicle" to it },
            "Shops" to stops.size.toString(), "Printed" to now()),
        stops.map { s ->
            Section(s.receipt.outletName, itemCols + Col("Qty", true), s.receipt.lines.map { item(it.product) + Q(it.requested) },
                total = listOf("", "Items: ${s.receipt.lines.size}", "", Q(s.receipt.lines.sumOf { it.requested })),
                meta = listOf("Request ${s.requestRef}  -  trip ${s.trip}  -  ${s.receipt.name}", "Received by: ______________"))
        }, company, listOf("Store", "Driver"), cutEachSection = false)

    fun shortage(company: String, data: List<ShortRequest>, from: LocalDate, to: LocalDate, onlyProblems: Boolean): Report {
        val cols = itemCols + listOf(Col("Req", true), Col("Deliv", true), Col("Recv", true), Col("Transit", true),
            Col("ToDel", true), Col("Short", true))
        val sections = data.sortedWith(compareBy({ it.requiredUtc }, { it.outlet })).mapNotNull { r ->
            val lines = r.lines.filter { !onlyProblems || it.short > 0 || it.toDeliver > 0 || it.transit > 0 }
            if (lines.isEmpty()) null
            else Section("${r.outlet}  -  ${r.requestRef}  -  required ${Dates.fmt(r.requiredUtc, false)}", cols,
                lines.map { item(it.product) + listOf(Q(it.requested), Q(it.delivered), Q(it.received), Q(it.transit), Q(it.toDeliver), Q(it.short)) },
                meta = r.trips)
        }
        return Report("SHORTAGE REPORT", listOf("Required" to period(from, to), "Printed" to now()) +
            (if (onlyProblems) listOf("Filter" to "only shortage / pending") else emptyList()), sections, company)
    }

    fun receiptNote(company: String, rc: Picking) = Report(
        "GOODS RECEIVED", listOf("Shop" to rc.outletName, "Delivery" to rc.name, "Issue" to rc.ref,
            "Vehicle run" to (rc.run?.toString() ?: "-"), "Status" to if (rc.state == "done") "Received ${Dates.fmt(rc.dateDoneUtc)}" else "Pending"),
        listOf(Section("", itemCols + Col("Qty", true), rc.lines.map { item(it.product) + Q(it.requested) })),
        company, listOf("Received by"))

    @Suppress("unused")
    fun chainSummary(ch: Chain) = ch.pickings.joinToString { it.name }
}
