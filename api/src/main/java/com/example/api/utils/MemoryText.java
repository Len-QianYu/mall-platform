package com.example.api.utils;

public final class MemoryText {
    private MemoryText() {}
    public static String redact(String value) {
        if (value == null) return "";
        return value.replaceAll("(?i)Bearer\\s+[A-Za-z0-9._~+/-]+", "[登录凭据已隐藏]")
            .replaceAll("sk-[A-Za-z0-9_-]{12,}", "[密钥已隐藏]")
            .replaceAll("(?<![0-9])1[3-9][0-9]{9}(?![0-9])", "[手机号已隐藏]")
            .replaceAll("(?i)(密码|password)\\s*[:：=]\\s*[^\\s，。]+", "$1：[已隐藏]")
            .replaceAll("收货地址\\s*(?:是|为|[:：])[^\\r\\n]+", "收货地址：[已隐藏]");
    }
}
