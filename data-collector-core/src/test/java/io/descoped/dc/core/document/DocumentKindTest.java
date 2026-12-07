package io.descoped.dc.core.document;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DocumentKindTest {

    static byte[] latin1(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    static byte[] zip(String... names) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (String name : names) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(latin1("<a/>"));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    @ParameterizedTest
    @CsvSource({
            "text/html, HTML",
            "'TEXT/HTML; charset=utf-8', HTML",
            "application/xhtml+xml, HTML",
            "application/xml, XML",
            "text/xml, XML",
            "application/atom+xml, XML",
            "image/svg+xml, XML",
            "application/json, JSON",
            "application/vnd.brreg.enhetsregisteret.enhet.v2+json, JSON",
            "application/x-ndjson, JSON",
            "text/plain, TEXT",
            "text/csv, TEXT",
            "application/pdf, PDF",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document, DOCX",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet, XLSX",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation, PPTX",
            "application/vnd.ms-excel, BINARY",
            "image/png, PNG",
            "image/jpeg, JPEG",
            "image/gif, GIF",
            "image/webp, WEBP",
            "image/tiff, BINARY",
            "video/mp4, BINARY",
            "application/gzip;charset=UTF-8, GZIP",
            "application/vnd.brreg.enhetsregisteret.enhet.v2+gzip, GZIP",
            "application/zip, ZIP",
            "application/epub+zip, ZIP",
            "application/javascript, OTHER",
            "application/jwt, OTHER"})
    void thatTheContentTypeDecidesWhateverTheBytes(String contentType, DocumentKind kind) {
        assertEquals(kind, DocumentKind.of(contentType, latin1("%PDF-1.7")));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "<!DOCTYPE html><title>a</title> | HTML",
            "<html lang=en> | HTML",
            "<!-- a page --> | HTML",
            "<?xml version='1.0'?><a/> | XML",
            "<feed><entry/></feed> | TEXT",
            "{\"a\": 1} | JSON",
            "[1, 2] | JSON",
            "id;name | TEXT",
            "%PDF-1.7 | PDF",
            "GIF89a | GIF",
            "GIF87a | GIF"})
    void thatTheFirstBytesDecideWithoutAContentType(String body, DocumentKind kind) {
        for (String contentType : new String[]{null, "", "application/octet-stream", "binary/octet-stream"}) {
            assertEquals(kind, DocumentKind.of(contentType, latin1(body)), contentType);
        }
    }

    @Test
    void thatBinaryFormatsAreSniffed() throws IOException {
        assertEquals(DocumentKind.PNG, DocumentKind.of(null, latin1("\u0089PNG\r\n\u001a\n\0\0")));
        assertEquals(DocumentKind.JPEG, DocumentKind.of(null, latin1("ÿØÿà")));
        assertEquals(DocumentKind.WEBP, DocumentKind.of(null, latin1("RIFF\u0010\0\0\0WEBPVP8 ")));
        assertEquals(DocumentKind.GZIP, DocumentKind.of(null, latin1("\u001f\u008b\u0008\0\0")));
        assertEquals(DocumentKind.BINARY, DocumentKind.of(null, latin1("a\0b")));
        assertEquals(DocumentKind.ZIP, DocumentKind.of(null, zip("a.txt")));
        assertEquals(DocumentKind.DOCX, DocumentKind.of(null, zip("[Content_Types].xml", "word/document.xml")));
        assertEquals(DocumentKind.XLSX, DocumentKind.of(null, zip("[Content_Types].xml", "_rels/.rels",
                "xl/workbook.xml")));
        assertEquals(DocumentKind.PPTX, DocumentKind.of(null, zip("[Content_Types].xml", "ppt/presentation.xml")));
        // a folder of an application is not enough: an Office document says its content types
        assertEquals(DocumentKind.ZIP, DocumentKind.of(null, zip("word/list.txt")));
    }

    @Test
    void thatABrokenZipIsAZip() throws IOException {
        byte[] whole = zip("[Content_Types].xml", "xl/workbook.xml");
        for (int length = 4; length < whole.length; length++) {
            byte[] cut = new byte[length];
            System.arraycopy(whole, 0, cut, 0, length);
            DocumentKind.of(null, cut);
        }
        byte[] beyond = whole.clone();
        // the directory's offset points past the file
        beyond[beyond.length - 6] = (byte) 0xFF;
        beyond[beyond.length - 5] = (byte) 0xFF;
        beyond[beyond.length - 4] = (byte) 0xFF;
        beyond[beyond.length - 3] = (byte) 0x7F;
        assertEquals(DocumentKind.ZIP, DocumentKind.of(null, beyond));
    }

    @Test
    void thatAnEmptyDocumentIsText() {
        assertEquals(DocumentKind.TEXT, DocumentKind.of(null, new byte[0]));
        assertEquals(DocumentKind.TEXT, DocumentKind.of(null, latin1("ï»¿  ")));
    }
}
