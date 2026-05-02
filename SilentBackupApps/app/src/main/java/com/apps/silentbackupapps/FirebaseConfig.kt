package com.apps.silentbackupapps

/**
 * ╔══════════════════════════════════════════════════════════╗
 * ║           YOUR FIREBASE CONFIGURATION                   ║
 * ║  Fill these in from your Firebase Console               ║
 * ║  firebase.google.com → Your Project → Project Settings  ║
 * ╚══════════════════════════════════════════════════════════╝
 */
object FirebaseConfig {

    // From Firebase Console → Project Settings → General → Your apps
    const val API_KEY        = "AIzaSyDSPzE__ZOc1opxis-nZ1oXhaBpTegFupA"
    const val PROJECT_ID     = "my-private-backup-8215a"
    const val APP_ID         = "AIzaSyDSPzE__ZOc1opxis-nZ1oXhaBpTegFupA" // Added for manual initialization
    const val STORAGE_BUCKET = "my-private-backup-8215a.firebasestorage.app"

    // ── Backup Schedule ──────────────────────────────────────
    const val BACKUP_HOUR_24H       = 4          // 4 = 4:00 AM
    const val BACKUP_EVERY_N_DAYS   = 2          // every 2 days

    // ── What to back up ──────────────────────────────────────
    const val BACKUP_PHOTOS         = true
    const val BACKUP_VIDEOS         = true
    const val BACKUP_CALL_LOGS      = true

    // ── Upload limits (to protect your free Firebase quota) ──
    const val MAX_PHOTOS_PER_RUN    = 50         // photos per backup run
    const val MAX_VIDEO_SIZE_MB     = 100        // skip videos larger than this
    const val ONLY_UPLOAD_ON_WIFI   = true       // don't use mobile data
}
