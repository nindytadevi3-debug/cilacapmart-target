
//
// ==========================================================================
// 1. IMPORT MODUL k6
// ==========================================================================

// Mengimpor modul http untuk mengirim request HTTP (GET, POST, dll.)
import http from 'k6/http';

// Mengimpor check dan sleep
import { check, sleep } from 'k6';

//
// ==========================================================================
// 2. KONFIGURASI ENVIRONMENT VARIABLES
// ==========================================================================

// Alamat server
const BASE = __ENV.BASE_URL || 'http://127.0.0.1:8080';

// Jumlah pengguna virtual maksimal, default 32 pengguna
const VU_MAKS = Number(__ENV.VU_MAKS || 32);

//
// ==========================================================================
// 3. PENGATURAN SKENARIO BEBAN & BATAS KELULUSAN
// ==========================================================================

export const options = {
  stages: [
    { duration: '10s', target: VU_MAKS },
    { duration: '60s', target: VU_MAKS },
    { duration: '5s', target: 0 },
  ],

  thresholds: {
    // Tingkat kegagalan HTTP harus di bawah 1%
    http_req_failed: ['rate<0.01'],

    // Batas waktu respons p95 setiap endpoint
    'http_req_duration{name:daftar}': ['p(95)<200'],
    'http_req_duration{name:detail}': ['p(95)<200'],
    'http_req_duration{name:pesanan}': ['p(95)<500'],
  },
};

//
// ==========================================================================
// 4. ALUR PERILAKU PENGGUNA VIRTUAL
// ==========================================================================

export default function () {

  // LANGKAH 1: Membuka katalog daftar produk
  const daftar = http.get(`${BASE}/api/produk`, {
    tags: { name: 'daftar' }
  });

  check(daftar, {
    'daftar produk 200': (r) => r.status === 200
  });

  // Jeda pengguna membaca daftar produk
  sleep(Math.random() + 0.5);

  // LANGKAH 2: Melihat detail salah satu produk
  const id = Math.floor(Math.random() * 5) + 1;

  const detail = http.get(`${BASE}/api/produk/${id}`, {
    tags: { name: 'detail' }
  });

  check(detail, {
    'detail produk 200': (r) => r.status === 200
  });

  // Jeda pengguna membaca detail produk
  sleep(Math.random() + 0.5);

  // LANGKAH 3: Membuat pesanan baru
  const pesanan = http.post(
    `${BASE}/api/pesanan`,
    JSON.stringify({ produkId: id, jumlah: 1 }),
    {
      headers: { 'Content-Type': 'application/json' },
      tags: { name: 'pesanan' }
    }
  );

  check(pesanan, {
    'pesanan 201': (r) => r.status === 201
  });

  // Jeda sebelum iterasi berikutnya
  sleep(Math.random() + 0.5);
}
