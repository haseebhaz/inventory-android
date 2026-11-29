package com.haseeb.inventory.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Outlet(val locationId: Int, val name: String)

/** Everything from Settings (same meaning as the Windows app's settings). */
data class AppConfig(
    val url: String = "",
    val db: String = "",
    val login: String = "",
    val staySignedIn: Boolean = true,
    val mode: String = "outlet",              // "store" | "outlet"
    val myOutletId: Int = 0,                  // outlet mode: this device's shop
    val pickingTypeId: Int = 0,
    val storeLocationId: Int = 0,
    val transitLocationId: Int = 0,
    val outlets: List<Outlet> = emptyList(),
    val departmentLevel: String = "top",      // top | full | last
    val company: String = "",
    val cutoffTime: String = "21:00",
    val productFilterLabel: String = "Shop Product",
    val productFilterField: String = "",
    // printer
    val btPrinterAddress: String = "",
    val btPrinterName: String = "",
    val escposMode: String = "text",          // text | image (Arabic names)
    val thermalChars: Int = 48,               // 80mm = 48, 58mm = 32
    val thermalDots: Int = 576,               // 80mm = 576, 58mm = 384
    val fontScale: Float = 1.0f,
) {
    val isStore get() = mode == "store"
    fun outletName(id: Int?): String = outlets.firstOrNull { it.locationId == id }?.name ?: "Location $id"

    fun toJson(): JSONObject = JSONObject()
        .put("url", url).put("db", db).put("login", login).put("staySignedIn", staySignedIn)
        .put("mode", mode).put("myOutletId", myOutletId).put("pickingTypeId", pickingTypeId)
        .put("storeLocationId", storeLocationId).put("transitLocationId", transitLocationId)
        .put("outlets", JSONArray(outlets.map { JSONObject().put("id", it.locationId).put("name", it.name) }))
        .put("departmentLevel", departmentLevel).put("company", company).put("cutoffTime", cutoffTime)
        .put("productFilterLabel", productFilterLabel).put("productFilterField", productFilterField)
        .put("btPrinterAddress", btPrinterAddress).put("btPrinterName", btPrinterName)
        .put("escposMode", escposMode).put("thermalChars", thermalChars).put("thermalDots", thermalDots)
        .put("fontScale", fontScale.toDouble())

    companion object {
        fun fromJson(j: JSONObject): AppConfig {
            val o = j.optJSONArray("outlets") ?: JSONArray()
            return AppConfig(
                url = j.optString("url"), db = j.optString("db"), login = j.optString("login"),
                staySignedIn = j.optBoolean("staySignedIn", true), mode = j.optString("mode", "outlet"),
                myOutletId = j.optInt("myOutletId"), pickingTypeId = j.optInt("pickingTypeId"),
                storeLocationId = j.optInt("storeLocationId"), transitLocationId = j.optInt("transitLocationId"),
                outlets = (0 until o.length()).map { o.getJSONObject(it).let { x -> Outlet(x.getInt("id"), x.getString("name")) } },
                departmentLevel = j.optString("departmentLevel", "top"), company = j.optString("company"),
                cutoffTime = j.optString("cutoffTime", "21:00"),
                productFilterLabel = j.optString("productFilterLabel", "Shop Product"),
                productFilterField = j.optString("productFilterField"),
                btPrinterAddress = j.optString("btPrinterAddress"), btPrinterName = j.optString("btPrinterName"),
                escposMode = j.optString("escposMode", "text"), thermalChars = j.optInt("thermalChars", 48),
                thermalDots = j.optInt("thermalDots", 576), fontScale = j.optDouble("fontScale", 1.0).toFloat(),
            )
        }
    }
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("inventory_settings", Context.MODE_PRIVATE)

    fun load(): AppConfig = prefs.getString("config", null)?.let {
        try { AppConfig.fromJson(JSONObject(it)) } catch (e: Exception) { AppConfig() }
    } ?: AppConfig()

    fun save(cfg: AppConfig) = prefs.edit().putString("config", cfg.toJson().toString()).apply()

    // ---- API key / password: encrypted with an Android Keystore key (never stored as plain text) ----
    fun saveSecret(secret: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val enc = c.doFinal(secret.toByteArray())
        prefs.edit()
            .putString("s_iv", Base64.encodeToString(c.iv, Base64.NO_WRAP))
            .putString("s_ct", Base64.encodeToString(enc, Base64.NO_WRAP)).apply()
    }

    fun loadSecret(): String? = try {
        val iv = prefs.getString("s_iv", null); val ct = prefs.getString("s_ct", null)
        if (iv == null || ct == null) null else {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(c.doFinal(Base64.decode(ct, Base64.NO_WRAP)))
        }
    } catch (e: Exception) { null }

    fun clearSecret() = prefs.edit().remove("s_iv").remove("s_ct").apply()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return gen.generateKey()
    }

    // ---- Favourites per shop (kept on this phone; Export/Import to copy) ----
    fun loadFavourites(outletId: Int): List<Favourite> {
        val a = try { JSONArray(prefs.getString("fav_$outletId", null) ?: "[]") } catch (e: Exception) { JSONArray() }
        return (0 until a.length()).map { a.getJSONObject(it).let { j -> Favourite(j.getInt("id"), j.optString("name"), j.optString("code"), j.optDouble("qty", 0.0)) } }
    }

    fun saveFavourites(outletId: Int, list: List<Favourite>) =
        prefs.edit().putString("fav_$outletId", favouritesToJson(list).toString()).apply()

    companion object {
        private const val ALIAS = "inventory_secret_key"
        fun favouritesToJson(list: List<Favourite>) = JSONArray(list.map {
            JSONObject().put("id", it.productId).put("name", it.name).put("code", it.code).put("qty", it.defaultQty)
        })
        fun favouritesFromJson(text: String): List<Favourite> {
            val t = text.trim()
            val a = if (t.startsWith("{")) JSONObject(t).optJSONArray("favourites") ?: JSONArray() else JSONArray(t)
            return (0 until a.length()).map { i ->
                val j = a.getJSONObject(i)
                Favourite(j.optInt("id", j.optInt("product_id")), j.optString("name"),
                    j.optString("code", j.optString("default_code")), j.optDouble("qty", j.optDouble("default_qty", 0.0)))
            }.filter { it.productId > 0 }
        }
    }
}

data class Favourite(val productId: Int, val name: String, val code: String, val defaultQty: Double)
