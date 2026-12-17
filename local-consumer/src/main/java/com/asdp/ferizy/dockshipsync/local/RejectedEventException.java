package com.asdp.ferizy.dockshipsync.local;

/**
 * Event yang tidak akan pernah berhasil diproses walaupun dikirim ulang
 * (format salah, schema tidak didukung, atau tujuan pelabuhan berbeda).
 */
public class RejectedEventException extends RuntimeException {
    public RejectedEventException(String message) { super(message); }
}
