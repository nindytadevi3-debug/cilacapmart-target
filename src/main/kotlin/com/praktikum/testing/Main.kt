package com.praktikum.testing
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

// =========================================================================
// KONFIGURASI KAPASITAS SERVER (Dapat diubah melalui Environment Variable)
// =========================================================================
private val jumlahPekerja = System.getenv("POOL_PEKERJA")?.toIntOrNull() ?: 8
private val jumlahKoneksiDb = System.getenv("POOL_DB")?.toIntOrNull() ?: 2

private val pekerja = Semaphore(jumlahPekerja)
private val kolamDb = Semaphore(jumlahKoneksiDb)

// =========================================================================
// METRIK INTERNAL SERVER (Thread-safe menggunakan Atomic variables)
// =========================================================================
private val totalPermintaan = AtomicLong()
private val totalDitolak = AtomicLong()
private val pekerjaAktif = AtomicInteger()
private val dbAktif = AtomicInteger()

private val produk = mapOf(
    1 to ("Sauce Labs Backpack" to 29.99),
    2 to ("Sauce Labs Bike Light" to 9.99),
    3 to ("Sauce Labs Bolt T-Shirt" to 15.99),
    4 to ("Sauce Labs Fleece Jacket" to 49.99),
    5 to ("Sauce Labs Onesie" to 7.99)
)

private const val DAFTAR_PRODUK = """[
  {"id":1,"nama":"Sauce Labs Backpack","harga":29.99},
  {"id":2,"nama":"Sauce Labs Bike Light","harga":9.99},
  {"id":3,"nama":"Sauce Labs Bolt T-Shirt","harga":15.99},
  {"id":4,"nama":"Sauce Labs Fleece Jacket","harga":49.99},
  {"id":5,"nama":"Sauce Labs Onesie","harga":7.99}
]"""

private fun kirim(t: HttpExchange, kode: Int, isi: String) {
    val data = isi.toByteArray(Charsets.UTF_8)
    t.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
    t.sendResponseHeaders(kode, data.size.toLong())
    t.responseBody.use { it.write(data) }
}

private fun tunda(dasarMs: Long) {
    Thread.sleep(dasarMs + Random.nextLong(0, 10))
}

private fun tolak(t: HttpExchange) {
    totalDitolak.incrementAndGet()
    kirim(t, 503, """{"error":"server sibuk"}""")
}

// =========================================================================
// MIDDLEWARE PENGATUR WORKER THREAD
// =========================================================================
private fun denganPekerja(t: HttpExchange, kerja: () -> Pair<Int, String>?) {
    totalPermintaan.incrementAndGet()
    if (!pekerja.tryAcquire(300, TimeUnit.MILLISECONDS)) {
        tolak(t)
        return
    }
    pekerjaAktif.incrementAndGet()
    try {
        val hasil = kerja()
        if (hasil == null) tolak(t) else kirim(t, hasil.first, hasil.second)
    } finally {
        pekerjaAktif.decrementAndGet()
        pekerja.release()
    }
}

fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", port), 0)
    server.executor = Executors.newCachedThreadPool()

    // 1. Endpoint Health Check
    server.createContext("/health") { t ->
        kirim(t, 200, """{"status":"ok"}""")
    }

    // 2. Endpoint Observability / Metrics
    server.createContext("/metrics") { t ->
        kirim(
            t, 200,
            """{"total":${totalPermintaan.get()},"ditolak":${totalDitolak.get()},""" +
                    """"pekerjaAktif":${pekerjaAktif.get()},"dbAktif":${dbAktif.get()},""" +
                    """"poolPekerja":$jumlahPekerja,"poolDb":$jumlahKoneksiDb}"""
        )
    }

    // 3. Endpoint Katalog Produk
    server.createContext("/api/produk") { t ->
        if (t.requestMethod != "GET") {
            kirim(t, 405, """{"error":"metode tidak diizinkan"}""")
            return@createContext
        }
        val jalur = t.requestURI.path
        denganPekerja(t) {
            tunda(20)
            if (jalur == "/api/produk") {
                Pair(200, DAFTAR_PRODUK)
            } else {
                val id = jalur.removePrefix("/api/produk/").toIntOrNull()
                val data = if (id == null) null else produk[id]
                if (data == null) {
                    Pair(404, """{"error":"produk tidak ditemukan"}""")
                } else {
                    Pair(200, """{"id":$id,"nama":"${data.first}","harga":${data.second}}""")
                }
            }
        }
    }

    // 4. Endpoint Pemesanan
    server.createContext("/api/pesanan") { t ->
        if (t.requestMethod != "POST") {
            kirim(t, 405, """{"error":"metode tidak diizinkan"}""")
            return@createContext
        }
        t.requestBody.readAllBytes()
        denganPekerja(t) {
            if (!kolamDb.tryAcquire(300, TimeUnit.MILLISECONDS)) {
                return@denganPekerja null
            }
            dbAktif.incrementAndGet()
            try {
                tunda(100)
                Pair(201, """{"status":"dibuat"}""")
            } finally {
                dbAktif.decrementAndGet()
                kolamDb.release()
            }
        }
    }

    // 5. Endpoint Laporan Berat
    server.createContext("/api/laporan") { t ->
        if (t.requestMethod != "GET") {
            kirim(t, 405, """{"error":"metode tidak diizinkan"}""")
            return@createContext
        }
        denganPekerja(t) {
            tunda(300)
            Pair(200, """{"laporan":"ringkasan penjualan"}""")
        }
    }

    server.start()
    println("Layanan target aktif di http://127.0.0.1:$port")
    println("Konfigurasi: Pekerja=$jumlahPekerja, Koneksi DB=$jumlahKoneksiDb. Tekan Ctrl+C untuk berhenti.")
}