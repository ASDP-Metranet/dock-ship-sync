-- PLAN-6 K4: created_at diisi jam WIB saat INSERT yang tidak menyebut kolom itu.
-- Tidak dijadikan NOT NULL supaya INSERT aplikasi lain tidak gagal. Bisa dijalankan dua kali.
ALTER TABLE dock_ship MODIFY (created_at DEFAULT CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0)))
/
