package com.example.api.utils;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import com.example.api.exception.ValidateFailedException;

class KnowledgeFilesTests {
    @Test void recognizesUtf8BomAndSanitizesOriginalFilename() {
        byte[] bytes = "\ufeff退款规则\r\n管理员审核后退款".getBytes(StandardCharsets.UTF_8);
        var file = KnowledgeFiles.validate("../../规则.TXT", bytes, 1000, 1000);
        assertEquals("规则.TXT", file.filename()); assertFalse(file.text().startsWith("\ufeff"));
        assertArrayEquals(bytes, file.bytes()); assertEquals(64, file.hash().length());
    }
    @Test void rejectsBinaryWrongEncodingSpoofedPdfAndOversize() {
        assertThrows(ValidateFailedException.class, () -> KnowledgeFiles.validate("bad.txt", new byte[]{(byte)0xff}, 1000, 1000));
        assertThrows(ValidateFailedException.class, () -> KnowledgeFiles.validate("bad.txt", new byte[]{65,0,66}, 1000, 1000));
        assertThrows(ValidateFailedException.class, () -> KnowledgeFiles.validate("fake.pdf", "hello".getBytes(), 1000, 1000));
        assertThrows(ValidateFailedException.class, () -> KnowledgeFiles.validate("big.txt", new byte[11], 10, 10));
        assertThrows(ValidateFailedException.class, () -> KnowledgeFiles.validate("bad.exe", new byte[]{65}, 1000, 1000));
    }
}
