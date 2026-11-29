package com.haseeb.inventory.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

class PendingRequestExists(val pending: Picking) :
    Exception("This shop already has a pending request ${pending.name}. Only one request can be pending until the store marks it To Do.")

/**
 * Business logic - a port of the Windows app's services.py, so both apps read and write
 * exactly the same Odoo data:
 *
 * 1. REQUEST (outlet): internal transfer Central Store -> Transit, origin "SR/<outlet_loc_id>/<outlet name>",
 *    state draft. "Sent" = origin ends with "|SENT@<utc time>". Editable while draft.
 * 2. MARK AS TO DO (store): action_confirm (draft -> Ready). The shop can't edit any more.
 * 3. ISSUE = one trip: the open transfer is validated with the loaded quantities. Short quantities stay in an
 *    Odoo BACKORDER for the next trip, or the request is closed short (backorder cancelled).
 * 4. RECEIPT (auto, per trip): Transit -> Outlet, origin "SRR/<outlet_loc_id>/<issued transfer ref>/R<run>".
 * 5. RECEIVE (outlet): validated on Accept.
 */
class StockService(val c: OdooClient, var cfg: AppConfig) {

    companion object {
        const val REQ_PREFIX = "SR/"
        const val RCV_PREFIX = "SRR/"
        const val NO_REQUEST_NOTE = "Issued by store without request"
        val OPEN_STATES = listOf("confirmed", "waiting", "assigned")
        private val SENT_RE = Regex("""\|SENT@(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)$""")
        private val ORIGIN_RE = Regex("""^SRR?/(\d+)/(.*)$""")
        private val RUN_RE = Regex("""^(.*)/R(\d+)$""")

        fun splitSent(origin: String): Pair<String, String?> {
            val m = SENT_RE.find(origin) ?: return origin to null
            return origin.substring(0, m.range.first) to m.groupValues[1]
        }

        /** 'SR/12/Shop A' -> (12, 'Shop A', null); 'SRR/12/WH/INT/00005/R2' -> (12, 'WH/INT/00005', 2) */
        fun parseOrigin(originFull: String): Triple<Int?, String, Int?> {
            val origin = splitSent(originFull).first
            val m = ORIGIN_RE.find(origin) ?: return Triple(null, "", null)
            var ref = m.groupValues[2]; var run: Int? = null
            if (origin.startsWith(RCV_PREFIX)) RUN_RE.find(ref)?.let { ref = it.groupValues[1]; run = it.groupValues[2].toInt() }
            return Triple(m.groupValues[1].toInt(), ref, run)
        }

        val PRODUCT_FIELDS = listOf("id", "display_name", "name", "default_code", "barcode", "uom_id", "categ_id", "tracking", "type")
        val PICK_FIELDS = listOf("id", "name", "origin", "state", "scheduled_date", "date_done", "create_date",
            "note", "location_id", "location_dest_id", "backorder_id")
    }

    private val categCache = HashMap<Int, String>()
    private var filterField: String? = null
    var catalog: List<Product> = emptyList()
        private set

    // ---------------------------------------------------------------- setup
    fun checkSetup() {
        if (cfg.pickingTypeId == 0 || cfg.storeLocationId == 0 || cfg.transitLocationId == 0)
            throw AppError("Settings incomplete: choose Operation type, Store location and Transit location in Settings.")
        if (cfg.outlets.isEmpty()) throw AppError("No outlets configured. Tick the outlet locations in Settings.")
    }

    fun listLocations(): List<Pair<Int, String>> =
        c.searchRead("stock.location", dom(arrayOf("usage", "in", listOf("internal", "transit"))),
            listOf("id", "complete_name", "usage"), order = "complete_name")
            .map { it.getInt("id") to (it.str("complete_name") + if (it.str("usage") == "transit") "  (transit)" else "") }

    fun listPickingTypes(): List<Pair<Int, String>> =
        c.searchRead("stock.picking.type", dom(arrayOf("code", "=", "internal")), listOf("id", "display_name"))
            .map { it.getInt("id") to it.str("display_name") }

    // -------------------------------------------------------- product filter
    /** Technical name of the 'Shop Product' boolean (auto-detected by its label). "" = no filter. */
    fun productFilterField(): String {
        filterField?.let { return it }
        var name = cfg.productFilterField.trim()
        val label = cfg.productFilterLabel.trim()
        if (name.isEmpty() && label.isNotEmpty()) {
            val fields = c.execute("product.product", "fields_get", JSONArray(),
                JSONObject().put("attributes", JSONArray(listOf("string", "type")))) as JSONObject
            val hits = fields.keys().asSequence().filter {
                val d = fields.getJSONObject(it)
                d.optString("type") == "boolean" && d.optString("string").trim().equals(label, true)
            }.toList()
            if (hits.size > 1) throw AppError("More than one field is labelled '$label': ${hits.joinToString()}. Set the technical name in Settings.")
            if (hits.isEmpty()) throw AppError("No product field labelled '$label' was found. Check the label in Settings, or clear it to allow all products.")
            name = hits[0]
        }
        filterField = name
        return name
    }

    private fun productDomain(): JSONArray {
        val d = dom(arrayOf("type", "=", "consu"))
        val f = productFilterField()
        if (f.isNotEmpty()) d.put(JSONArray(listOf(f, "=", true)))
        return d
    }

    private fun toProduct(j: JSONObject) = Product(
        id = j.getInt("id"), name = j.str("name"), displayName = j.str("display_name").ifEmpty { j.str("name") },
        code = j.str("default_code"), barcode = j.str("barcode"), uomId = j.m2oId("uom_id") ?: 0,
        uom = j.m2oName("uom_id"), categId = j.m2oId("categ_id"), categName = j.m2oName("categ_id"),
        tracking = j.str("tracking").ifEmpty { "none" },
    )

    /** All allowed (Shop Product) items, cached for fast search on the phone. */
    fun loadCatalog(force: Boolean = false): List<Product> {
        if (catalog.isNotEmpty() && !force) return catalog
        val list = c.searchRead("product.product", productDomain(), PRODUCT_FIELDS, order = "default_code, name").map(::toProduct)
        loadCategories(list.mapNotNull { it.categId }.distinct())
        catalog = list
        return list
    }

    /** Barcode or item code (exact), then name contains. */
    fun findProduct(code: String): Product? {
        val t = code.trim(); if (t.isEmpty()) return null
        val cat = loadCatalog()
        (cat.firstOrNull { it.barcode == t } ?: cat.firstOrNull { it.code.equals(t, true) })?.let { return it }
        for (field in listOf("barcode", "default_code")) {
            val r = c.searchRead("product.product", productDomain().plus(dom(arrayOf(field, "=", t))), PRODUCT_FIELDS, limit = 1)
            if (r.isNotEmpty()) return toProduct(r[0]).also { loadCategories(listOfNotNull(it.categId)) }
        }
        return null
    }

    fun search(text: String): List<Product> {
        val t = text.trim()
        val cat = loadCatalog()
        if (t.isEmpty()) return cat
        return cat.filter { it.name.contains(t, true) || it.code.contains(t, true) || it.barcode.contains(t) }
    }

    // ---------------------------------------------------------- department
    fun categoryPath(p: Product): List<String> {
        val full = p.categId?.let { categCache[it] } ?: p.categName
        var parts = full.split("/").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size > 1 && parts[0].equals("All", true)) parts = parts.drop(1)
        return parts.ifEmpty { listOf("No department") }
    }

    fun departmentOf(p: Product): String {
        val parts = categoryPath(p)
        return when (cfg.departmentLevel) { "last" -> parts.last(); "full" -> parts.joinToString(" / "); else -> parts.first() }
    }

    private fun loadCategories(ids: List<Int>) {
        val need = ids.filter { it !in categCache }
        if (need.isNotEmpty()) c.read("product.category", need, listOf("complete_name")).forEach {
            categCache[it.getInt("id")] = it.str("complete_name")
        }
    }

    // ------------------------------------------------------------- REQUEST
    data class ReqLine(val product: Product, val qty: Double)

    private fun moveVals(p: Product, qty: Double, src: Int, dest: Int) = JSONObject()
        .put("name", p.displayName).put("product_id", p.id).put("product_uom_qty", qty)
        .put("product_uom", p.uomId).put("location_id", src).put("location_dest_id", dest)

    private fun checkLines(lines: List<ReqLine>) {
        if (lines.isEmpty()) throw AppError("Add at least one product.")
        lines.forEach {
            if (it.qty <= 0) throw AppError("Quantity must be more than 0 for ${it.product.displayName}.")
            if (it.product.tracking != "none") throw AppError("${it.product.displayName} is lot/serial tracked; the app supports only untracked shop products.")
        }
    }

    private fun reqDomain() = dom(
        arrayOf("picking_type_id", "=", cfg.pickingTypeId),
        arrayOf("origin", "=like", "$REQ_PREFIX%"),
        arrayOf("location_dest_id", "=", cfg.transitLocationId))

    /** The shop's request that is still Draft / Sent (not To Do yet), or null. */
    fun pendingRequest(outletId: Int): Picking? {
        val r = pickings(reqDomain().plus(dom(arrayOf("backorder_id", "=", false), arrayOf("state", "=", "draft"),
            arrayOf("origin", "=like", "$REQ_PREFIX$outletId/%"))), order = "id desc", limit = 1)
        return r.firstOrNull()
    }

    fun createRequest(outletId: Int, required: LocalDate, note: String, lines: List<ReqLine>, submit: Boolean,
                      allowPending: Boolean = false, scheduledUtc: String? = null): Int {
        checkSetup(); checkLines(lines)
        if (!allowPending) pendingRequest(outletId)?.let { throw PendingRequestExists(it) }
        val src = cfg.storeLocationId; val dest = cfg.transitLocationId
        val origin = "$REQ_PREFIX$outletId/${cfg.outletName(outletId)}" + if (submit) "|SENT@${Dates.nowUtc()}" else ""
        return c.create("stock.picking", JSONObject()
            .put("picking_type_id", cfg.pickingTypeId).put("location_id", src).put("location_dest_id", dest)
            .put("origin", origin).put("scheduled_date", scheduledUtc ?: Dates.requiredUtc(required))
            .put("note", if (note.isBlank()) false else note)
            .put("move_ids", JSONArray(lines.map { cmdCreate(moveVals(it.product, it.qty, src, dest)) })))
    }

    fun updateDraftRequest(pickingId: Int, required: LocalDate, note: String, lines: List<ReqLine>, submit: Boolean) {
        checkLines(lines)
        val pk = c.read("stock.picking", listOf(pickingId), listOf("state", "move_ids", "origin")).firstOrNull()
            ?: throw AppError("Request not found.")
        if (pk.str("state") != "draft") throw AppError("The store has already accepted this request (Mark as To Do), so it can't be changed any more. Call the store, or send a new request for extra items.")
        val src = cfg.storeLocationId; val dest = cfg.transitLocationId
        val cmds = JSONArray()
        pk.intList("move_ids").forEach { cmds.put(cmdDelete(it)) }
        lines.forEach { cmds.put(cmdCreate(moveVals(it.product, it.qty, src, dest))) }
        val vals = JSONObject().put("scheduled_date", Dates.requiredUtc(required))
            .put("note", if (note.isBlank()) false else note).put("move_ids", cmds)
        if (submit) vals.put("origin", splitSent(pk.str("origin")).first + "|SENT@${Dates.nowUtc()}")
        c.write("stock.picking", listOf(pickingId), vals)
    }

    /** Second phone tried to create a request while one is pending: add its lines to the pending one. */
    fun addLinesToPending(pending: Picking, lines: List<ReqLine>, submit: Boolean) {
        val merged = LinkedHashMap<Int, ReqLine>()
        pending.lines.forEach { merged[it.productId] = ReqLine(it.product, it.requested) }
        lines.forEach { l -> merged[l.product.id] = ReqLine(l.product, (merged[l.product.id]?.qty ?: 0.0) + l.qty) }
        updateDraftRequest(pending.id, Dates.localDate(pending.scheduledUtc) ?: LocalDate.now().plusDays(1),
            pending.note, merged.values.toList(), submit || pending.isSent)
    }

    fun cancelRequest(pickingId: Int) {
        val st = c.read("stock.picking", listOf(pickingId), listOf("state")).firstOrNull()?.str("state")
        if (st == "done" || st == "cancel") throw AppError("This request is already issued or cancelled.")
        if (st != "draft" && !cfg.isStore) throw AppError("The store has already accepted this request. Call the store to cancel it.")
        c.method("stock.picking", "action_cancel", listOf(pickingId))
    }

    /** Store accepts NEW requests (Odoo "Mark as To Do"). */
    fun markTodo(ids: List<Int>) {
        if (ids.isEmpty()) return
        val drafts = c.read("stock.picking", ids, listOf("state")).filter { it.str("state") == "draft" }.map { it.getInt("id") }
        if (drafts.isNotEmpty()) c.method("stock.picking", "action_confirm", drafts)
    }

    // ------------------------------------------------------------ reading
    fun pickings(domain: JSONArray, order: String = "scheduled_date asc, id asc", limit: Int? = null): List<Picking> {
        val raw = c.searchRead("stock.picking", domain, PICK_FIELDS, order = order, limit = limit)
        return attachMoves(raw)
    }

    private fun attachMoves(raw: List<JSONObject>): List<Picking> {
        if (raw.isEmpty()) return emptyList()
        val moves = c.searchRead("stock.move", dom(arrayOf("picking_id", "in", raw.map { it.getInt("id") })),
            listOf("id", "picking_id", "product_id", "product_uom_qty", "quantity", "product_uom", "state"), order = "id")
            .map { Move(it.getInt("id"), it.m2oId("picking_id") ?: 0, it.m2oId("product_id") ?: 0,
                it.optDouble("product_uom_qty", 0.0), it.optDouble("quantity", 0.0), it.m2oName("product_uom"), it.str("state")) }
        val known = catalog.associateBy { it.id }.toMutableMap()
        val missing = moves.map { it.productId }.distinct().filter { it !in known }
        if (missing.isNotEmpty()) c.read("product.product", missing, PRODUCT_FIELDS).map(::toProduct).forEach { known[it.id] = it }
        loadCategories(known.values.mapNotNull { it.categId }.distinct())
        val byPick = moves.groupBy { it.pickingId }
        return raw.map { j ->
            val state = j.str("state")
            val origin = j.str("origin")
            val (outletId, ref, run) = parseOrigin(origin)
            val lines = (byPick[j.getInt("id")] ?: emptyList()).groupBy { it.productId }.map { (pid, ms) ->
                val p = known[pid] ?: Product(pid, "Product $pid", "Product $pid", "", "", 0, ms.first().uom, null, "", "none")
                val (req, iss) = reqIss(state, ms)
                Line(p, departmentOf(p), req, iss, ms)
            }
            Picking(
                id = j.getInt("id"), name = j.str("name"), origin = origin, state = state,
                scheduledUtc = j.str("scheduled_date"), dateDoneUtc = j.str("date_done"), createUtc = j.str("create_date"),
                note = j.str("note"), locationId = j.m2oId("location_id") ?: 0, locationDestId = j.m2oId("location_dest_id") ?: 0,
                backorderId = j.m2oId("backorder_id"), outletId = outletId, outletName = outletId?.let { cfg.outletName(it) } ?: "",
                ref = ref, run = run, sentAtUtc = splitSent(origin).second, lines = lines,
            )
        }
    }

    /** Requested vs issued for one product in one transfer (same rule as the Windows app). */
    private fun reqIss(state: String, moves: List<Move>): Pair<Double, Double> = when (state) {
        "done" -> moves.sumOf { it.demand } to moves.filter { it.state == "done" }.sumOf { it.quantity }
        "cancel" -> moves.sumOf { it.demand } to 0.0
        else -> moves.filter { it.state != "cancel" }.let { live -> live.sumOf { it.demand } to live.sumOf { it.quantity } }
    }

    fun request(id: Int): Picking? = pickings(dom(arrayOf("id", "=", id))).firstOrNull()

    fun requests(outletIds: List<Int>? = null, from: LocalDate? = null, to: LocalDate? = null,
                 states: List<String>? = null, dateField: String = "scheduled_date", rootsOnly: Boolean = false): List<Picking> {
        checkSetup()
        val d = reqDomain()
        states?.let { d.put(JSONArray(listOf("state", "in", JSONArray(it)))) }
        from?.let { d.put(JSONArray(listOf(dateField, ">=", Dates.dayUtc(it)))) }
        to?.let { d.put(JSONArray(listOf(dateField, "<=", Dates.dayUtc(it, true)))) }
        if (rootsOnly) d.put(JSONArray(listOf("backorder_id", "=", false)))
        if (outletIds != null && outletIds.size == 1) d.put(JSONArray(listOf("origin", "=like", "$REQ_PREFIX${outletIds[0]}/%")))
        val res = pickings(d)
        return if (outletIds == null) res else res.filter { it.outletId in outletIds }
    }

    /** Requests (roots) + all their backorders. */
    fun chains(roots: List<Picking>): List<Chain> {
        if (roots.isEmpty()) return emptyList()
        val all = roots.toMutableList()
        var frontier = roots.map { it.id }
        var guard = 0
        while (frontier.isNotEmpty() && guard++ < 10) {
            val next = pickings(dom(arrayOf("backorder_id", "in", frontier)), order = "id asc")
            all += next; frontier = next.map { it.id }
        }
        val parent = all.associate { it.id to it.backorderId }
        fun rootOf(id: Int): Int { var x = id; var g = 0; while (parent[x] != null && g++ < 20) x = parent[x]!!; return x }
        val grouped = all.groupBy { rootOf(it.id) }
        return roots.map { r -> Chain(r, grouped[r.id]?.sortedBy { it.id } ?: listOf(r)) }
    }

    fun chainOf(p: Picking): Chain {
        var root = p; var g = 0
        while (root.backorderId != null && g++ < 20) root = request(root.backorderId!!) ?: break
        return chains(listOf(root)).first()
    }

    fun myRequests(outletId: Int, days: Long = 21): List<Picking> =
        requests(listOf(outletId), from = LocalDate.now().minusDays(days), dateField = "create_date", rootsOnly = true).sortedByDescending { it.id }

    fun lastRequest(outletId: Int): Chain? {
        val r = pickings(reqDomain().plus(dom(arrayOf("backorder_id", "=", false), arrayOf("state", "!=", "cancel"),
            arrayOf("origin", "=like", "$REQ_PREFIX$outletId/%"))), order = "id desc", limit = 1)
        return r.firstOrNull()?.let { chains(listOf(it)).first() }
    }

    /** Requested qty per product across a whole chain (each unit of demand lives in exactly one move). */
    fun chainRequested(ch: Chain): Map<Int, Pair<Product, Double>> {
        val m = LinkedHashMap<Int, Pair<Product, Double>>()
        ch.pickings.flatMap { it.lines }.forEach { l -> m[l.productId] = l.product to ((m[l.productId]?.second ?: 0.0) + l.moves.sumOf { it.demand }) }
        return m
    }

    /** This shop's most requested products in the last [days] days: (product, times, qty) */
    fun fastMoving(outletId: Int, days: Long = 30): List<Triple<Product, Int, Double>> {
        val list = requests(listOf(outletId), from = LocalDate.now().minusDays(days), dateField = "create_date")
            .filter { it.state != "cancel" }
        val times = HashMap<Int, Int>(); val qty = HashMap<Int, Double>(); val prod = HashMap<Int, Product>()
        list.forEach { p -> p.lines.forEach { l ->
            prod[l.productId] = l.product
            if (p.backorderId == null) times[l.productId] = (times[l.productId] ?: 0) + 1
            qty[l.productId] = (qty[l.productId] ?: 0.0) + l.moves.sumOf { it.demand }
        } }
        return prod.values.map { Triple(it, times[it.id] ?: 0, qty[it.id] ?: 0.0) }
            .sortedWith(compareByDescending<Triple<Product, Int, Double>> { it.second }.thenByDescending { it.third })
    }

    // --------------------------------------------------------------- ISSUE
    /** Requests for the store's Issue list: NEW (sent drafts) + To Do + open balances. */
    fun issueList(from: LocalDate?, to: LocalDate?): List<Picking> =
        requests(from = from, to = to, states = listOf("draft") + OPEN_STATES)
            .filter { it.state != "draft" || it.isSent }
            .sortedWith(compareByDescending<Picking> { it.isNew }.thenBy { it.scheduledUtc }.thenBy { it.outletName })

    private fun runValidate(pickingId: Int, keepBalance: Boolean) {
        var res = c.method("stock.picking", "button_validate", listOf(pickingId))
        var guard = 0
        while (res is JSONObject && res.optString("res_model").isNotEmpty() && guard++ < 4) {
            val model = res.getString("res_model")
            val ctx = res.optJSONObject("context") ?: JSONObject()
            if (model == "stock.backorder.confirmation") {
                val wiz = c.create(model, JSONObject().put("pick_ids", JSONArray().put(cmdLink(pickingId))), ctx)
                res = c.method(model, if (keepBalance) "process" else "process_cancel_backorder", listOf(wiz), ctx)
            } else throw AppError("Odoo asked for extra confirmation ($model). Please validate this transfer in Odoo.")
        }
        val st = c.read("stock.picking", listOf(pickingId), listOf("state")).firstOrNull()?.str("state")
        if (st != "done") throw AppError("Odoo did not complete the transfer (state: $st).")
    }

    /**
     * One trip. issued = productId -> qty; extra = products not on the request.
     * Returns (receipt id, balance picking id or null).
     */
    fun issue(pickingId: Int, issued: Map<Int, Double>, extra: List<ReqLine>, keepBalance: Boolean, run: Int): Pair<Int?, Int?> {
        var pk = request(pickingId) ?: throw AppError("Request not found.")
        if (pk.state == "draft") {
            if (!pk.isSent && !pk.noRequest) throw AppError("This request is still a draft at the outlet (not sent).")
            markTodo(listOf(pickingId)); pk = request(pickingId)!!
        }
        if (pk.state !in OPEN_STATES) throw AppError("This request is already issued or cancelled.")
        val total = issued.values.sum() + extra.sumOf { it.qty }
        if (total <= 0) throw AppError("Nothing to issue: all issued quantities are 0.")
        val want = issued.toMutableMap()
        if (extra.isNotEmpty()) {
            checkLines(extra)
            c.write("stock.picking", listOf(pickingId), JSONObject().put("move_ids",
                JSONArray(extra.map { cmdCreate(moveVals(it.product, it.qty, pk.locationId, pk.locationDestId)) })))
            if (c.searchRead("stock.move", dom(arrayOf("picking_id", "=", pickingId), arrayOf("state", "=", "draft")), listOf("id")).isNotEmpty())
                c.method("stock.picking", "action_confirm", listOf(pickingId))
            extra.forEach { want[it.product.id] = (want[it.product.id] ?: 0.0) + it.qty }
            pk = request(pickingId)!!
        }
        for (ln in pk.lines) {
            val q = want[ln.productId] ?: 0.0
            ln.moves.filter { it.state !in listOf("cancel", "done") }.forEachIndexed { i, m ->
                val v = if (i == 0) q else 0.0
                c.write("stock.move", listOf(m.id), JSONObject().put("quantity", v).put("picked", v > 0))
            }
        }
        runValidate(pickingId, keepBalance)
        val rid = ensureReceipt(pickingId, run)
        val bo = c.searchRead("stock.picking", dom(arrayOf("backorder_id", "=", pickingId), arrayOf("state", "in", OPEN_STATES)), listOf("id"), limit = 1)
        return rid to bo.firstOrNull()?.getInt("id")
    }

    /** Store issues without a request: creates the transfer itself (never LATE), then issues it. */
    fun issueWithoutRequest(outletId: Int, lines: List<ReqLine>, run: Int): Pair<Int?, Int?> {
        val pid = createRequest(outletId, LocalDate.now(), NO_REQUEST_NOTE, lines, submit = true, allowPending = true, scheduledUtc = Dates.nowUtc())
        markTodo(listOf(pid))
        return issue(pid, lines.associate { it.product.id to it.qty }, emptyList(), keepBalance = false, run = run)
    }

    /** Cancel an open balance (no more trips). */
    fun closeBalance(pickingId: Int) {
        val st = c.read("stock.picking", listOf(pickingId), listOf("state")).firstOrNull()?.str("state")
        if (st !in OPEN_STATES) throw AppError("Nothing open to close on this request.")
        c.method("stock.picking", "action_cancel", listOf(pickingId))
    }

    // ------------------------------------------------------------- RECEIPT
    private fun receiptDomain() = dom(
        arrayOf("picking_type_id", "=", cfg.pickingTypeId),
        arrayOf("origin", "=like", "$RCV_PREFIX%"),
        arrayOf("location_id", "=", cfg.transitLocationId))

    /** Transit -> Outlet transfer for one trip (created once). */
    fun ensureReceipt(issuedPickingId: Int, run: Int): Int? {
        val pk = request(issuedPickingId) ?: return null
        if (pk.state != "done" || pk.outletId == null) return null
        val prefix = "$RCV_PREFIX${pk.outletId}/${pk.name}"
        c.searchRead("stock.picking", dom("|", arrayOf("origin", "=", prefix), arrayOf("origin", "=like", "$prefix/R%")), listOf("id"), limit = 1)
            .firstOrNull()?.let { return it.getInt("id") }
        val lines = pk.lines.filter { it.issued > 0 }
        if (lines.isEmpty()) return null
        val src = cfg.transitLocationId; val dest = pk.outletId
        val rid = c.create("stock.picking", JSONObject()
            .put("picking_type_id", cfg.pickingTypeId).put("location_id", src).put("location_dest_id", dest)
            .put("origin", "$prefix/R$run").put("scheduled_date", pk.dateDoneUtc.ifEmpty { Dates.nowUtc() })
            .put("move_ids", JSONArray(lines.map {
                cmdCreate(JSONObject().put("name", it.product.displayName).put("product_id", it.productId)
                    .put("product_uom_qty", it.issued).put("product_uom", it.product.uomId)
                    .put("location_id", src).put("location_dest_id", dest))
            })))
        c.method("stock.picking", "action_confirm", listOf(rid))
        return rid
    }

    fun receipts(outletIds: List<Int>? = null, states: List<String>? = null, from: LocalDate? = null, to: LocalDate? = null,
                 run: Int? = null): List<Picking> {
        val d = receiptDomain()
        outletIds?.let { d.put(JSONArray(listOf("location_dest_id", "in", JSONArray(it)))) }
        states?.let { d.put(JSONArray(listOf("state", "in", JSONArray(it)))) }
        from?.let { d.put(JSONArray(listOf("scheduled_date", ">=", Dates.dayUtc(it)))) }
        to?.let { d.put(JSONArray(listOf("scheduled_date", "<=", Dates.dayUtc(it, true)))) }
        run?.let { d.put(JSONArray(listOf("origin", "=like", "%/R$it"))) }
        return pickings(d, order = "scheduled_date desc, id desc")
    }

    fun acceptReceipt(receiptId: Int) {
        val rc = request(receiptId) ?: throw AppError("Delivery not found.")
        if (rc.state == "done") throw AppError("Already received.")
        rc.lines.flatMap { it.moves }.filter { it.state !in listOf("done", "cancel") }.forEach {
            c.write("stock.move", listOf(it.id), JSONObject().put("quantity", it.demand).put("picked", true))
        }
        runValidate(receiptId, keepBalance = false)
    }

    // -------------------------------------------------------------- REPORTS
    /** Production: open demand of To Do requests (+ balances) by required date. Also counts NEW ones. */
    fun productionData(from: LocalDate, to: LocalDate): Pair<List<Picking>, List<Picking>> {
        val all = requests(from = from, to = to, states = listOf("draft") + OPEN_STATES)
        return all.filter { it.isOpen } to all.filter { it.isNew }
    }

    /** Requests (sent, To Do, issued) with required date in range, as chains. */
    fun requestChains(outletIds: List<Int>?, from: LocalDate, to: LocalDate): List<Chain> {
        val roots = requests(outletIds, from, to, rootsOnly = true).filter { it.state != "cancel" && (it.state != "draft" || it.isSent) }
        return chains(roots)
    }

    /** Shortage report: requested vs delivered vs received vs transit vs to-deliver vs short, per request. */
    fun shortage(outletIds: List<Int>?, from: LocalDate, to: LocalDate): List<ShortRequest> {
        val chains = requestChains(outletIds, from, to)
        // receipts of every issued transfer of these chains
        val names = chains.flatMap { ch -> ch.pickings.filter { it.state == "done" }.map { (it.outletId ?: 0) to it.name } }
        val received = HashMap<String, HashMap<Int, Double>>()   // picking name -> product -> qty received
        names.chunked(60).forEach { chunk ->
            val d = JSONArray()
            repeat(chunk.size - 1) { d.put("|") }
            chunk.forEach { (o, n) -> d.put(JSONArray(listOf("origin", "=like", "$RCV_PREFIX$o/$n/%"))) }
            pickings(receiptDomain().plus(d)).forEach { rc ->
                val m = received.getOrPut(rc.ref) { HashMap() }
                if (rc.state == "done") rc.lines.forEach { l -> m[l.productId] = (m[l.productId] ?: 0.0) + l.issued }
            }
        }
        return chains.map { ch ->
            val agg = LinkedHashMap<Int, DoubleArray>()   // req, deliv, recv, todel, short
            val prods = HashMap<Int, Line>()
            ch.pickings.forEach { p -> p.lines.forEach { l ->
                prods[l.productId] = l
                val a = agg.getOrPut(l.productId) { DoubleArray(5) }
                l.moves.forEach { m ->
                    a[0] += m.demand
                    when (m.state) {
                        "done" -> a[1] += m.quantity
                        "cancel" -> a[4] += m.demand
                        else -> a[3] += m.demand
                    }
                }
                if (p.state == "done") a[2] += received[p.name]?.get(l.productId) ?: 0.0
            } }
            ShortRequest(ch.root.outletId ?: 0, ch.root.outletName, ch.root.name, ch.root.scheduledUtc, ch.pickings.last().state,
                ch.pickings.filter { it.state == "done" }.mapIndexed { i, p -> "Trip ${i + 1}: ${Dates.fmt(p.dateDoneUtc)}" },
                agg.map { (pid, a) -> val l = prods[pid]!!
                    ShortLine(l.product, l.department, a[0], a[1], a[2], a[3], a[4]) })
        }
    }

    /** Driver dispatch note: deliveries (receipts) loaded on one vehicle run on a date. */
    data class DispatchStop(val receipt: Picking, val requestRef: String, val trip: Int)

    fun dispatch(date: LocalDate, run: Int): List<DispatchStop> {
        val rcs = receipts(from = date, to = date, run = run).filter { it.state != "cancel" }
        if (rcs.isEmpty()) return emptyList()
        val issued = pickings(dom(arrayOf("name", "in", rcs.map { it.ref }), arrayOf("picking_type_id", "=", cfg.pickingTypeId)))
        return rcs.sortedBy { it.outletName }.map { rc ->
            val ip = issued.firstOrNull { it.name == rc.ref }
            val ch = ip?.let { chainOf(it) }
            DispatchStop(rc, ch?.root?.name ?: rc.ref, ip?.let { ch?.tripOf(it.id) } ?: 1)
        }
    }
}
