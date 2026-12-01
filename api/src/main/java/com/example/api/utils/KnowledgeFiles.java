package com.example.api.utils;

import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import com.example.api.exception.ValidateFailedException;

public final class KnowledgeFiles {
    private KnowledgeFiles() {}
    public record ValidatedFile(String filename, String type, byte[] bytes, String text, String hash) {}

    public static ValidatedFile validate(String filename, byte[] bytes, long txtMax, long pdfMax) {
        String name = filename == null ? "" : filename.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).strip();
        if (name.isEmpty() || name.length() > 255 || name.chars().anyMatch(Character::isISOControl))
            throw new ValidateFailedException("文件名无效");
        String lower = name.toLowerCase(Locale.ROOT);
        boolean pdf = lower.endsWith(".pdf");
        if (!pdf && !lower.endsWith(".txt")) throw new ValidateFailedException("仅支持 TXT 和文本型 PDF 文件");
        if (bytes.length == 0 || bytes.length > (pdf ? pdfMax : txtMax))
            throw new ValidateFailedException(pdf ? "PDF 为空或超出大小限制" : "TXT 为空或超出大小限制");
        String text = null;
        if (pdf) {
            if (bytes.length < 5 || !new String(bytes, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-"))
                throw new ValidateFailedException("文件内容不是有效 PDF");
        } else {
            try {
                text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            } catch (CharacterCodingException error) {
                throw new ValidateFailedException("TXT 必须使用 UTF-8 编码，请转换编码后再上传");
            }
            if (text.startsWith("\ufeff")) text = text.substring(1);
            validateText(text);
        }
        return new ValidatedFile(name, pdf ? "PDF" : "TXT", bytes, text, hash(bytes));
    }

    public static void validateText(String text) {
        if (text == null || text.isBlank()) throw new ValidateFailedException("知识内容不能为空");
        if (text.length() > 1000000) throw new ValidateFailedException("文本过长，请拆分为多个文档");
        if (text.chars().anyMatch(c -> (Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t') || c == 0xfffd))
            throw new ValidateFailedException("TXT 包含二进制内容或乱码，请检查文件");
    }

    public static String hash(byte[] content) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)); }
        catch (java.security.NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }
}
