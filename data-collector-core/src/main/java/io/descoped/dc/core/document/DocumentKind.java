package io.descoped.dc.core.document;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * The kind of a document: from the answer's {@code Content-Type}, and from its first bytes only when it has none, or
 * {@code application/octet-stream} (or {@code binary/octet-stream}), a small part of the WHATWG's MIME sniffing. The
 * URL never decides. A query never reads a binary document; a media type dc has no kind for is {@link #OTHER}, which a
 * query reads as it is.
 */
public enum DocumentKind {

    /**
     * HTML or XHTML.
     */
    HTML(false),
    /**
     * XML.
     */
    XML(false),
    /**
     * JSON, a JSON stream of lines too.
     */
    JSON(false),
    /**
     * Any other text.
     */
    TEXT(false),
    /**
     * A media type dc has no kind for.
     */
    OTHER(false),
    /**
     * PDF.
     */
    PDF(true),
    /**
     * A Word document (Office Open XML).
     */
    DOCX(true),
    /**
     * An Excel workbook (Office Open XML).
     */
    XLSX(true),
    /**
     * A PowerPoint presentation (Office Open XML).
     */
    PPTX(true),
    /**
     * A PNG image.
     */
    PNG(true),
    /**
     * A JPEG image.
     */
    JPEG(true),
    /**
     * A GIF image.
     */
    GIF(true),
    /**
     * A WebP image.
     */
    WEBP(true),
    /**
     * A gzip file: content, not a content coding.
     */
    GZIP(true),
    /**
     * A ZIP file.
     */
    ZIP(true),
    /**
     * Any other binary content.
     */
    BINARY(true);

    /**
     * How many of the first bytes sniffing reads, as the WHATWG's resource header.
     */
    public static final int SNIFFED_BYTES = 1445;

    // the most entries of a ZIP read to tell an Office document
    private static final int ZIP_ENTRIES = 1000;
    private static final int END_OF_DIRECTORY_BYTES = 22;
    private static final int DIRECTORY_ENTRY_BYTES = 46;
    private static final int LONGEST_COMMENT = 0xFFFF;
    private static final String[] HTML_STARTS = {"<!doctype html", "<html", "<head", "<script", "<iframe", "<h1",
            "<div", "<font", "<table", "<a", "<style", "<title", "<b", "<body", "<br", "<p"};

    private final boolean binary;

    DocumentKind(boolean binary) {
        this.binary = binary;
    }

    /**
     * Whether a document of the kind is binary, which no query reads.
     *
     * @return {@code true} when it is
     */
    public boolean isBinary() {
        return binary;
    }

    /**
     * The kind as a manifest and a message name it: its name in lower case.
     *
     * @return the name
     */
    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * The kind of a document.
     *
     * @param contentType the {@code Content-Type}, or {@code null} when the answer has none
     * @param body        the document, or its first {@link #SNIFFED_BYTES} bytes or more; the entries of a ZIP, which
     *                    tell an Office document, are read only when it is whole
     * @return the kind
     */
    public static DocumentKind of(String contentType, byte[] body) {
        String type = contentType == null ? "" : contentType.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        if (type.isEmpty() || type.equals("application/octet-stream") || type.equals("binary/octet-stream")) {
            return sniffed(body);
        }
        return ofType(type);
    }

    private static DocumentKind ofType(String type) {
        return switch (type) {
            case "text/html", "application/xhtml+xml" -> HTML;
            case "application/json", "text/json", "application/x-ndjson", "application/ndjson" -> JSON;
            case "application/xml", "text/xml" -> XML;
            case "application/pdf" -> PDF;
            case "image/png" -> PNG;
            case "image/jpeg", "image/jpg" -> JPEG;
            case "image/gif" -> GIF;
            case "image/webp" -> WEBP;
            case "application/gzip", "application/x-gzip" -> GZIP;
            case "application/zip", "application/x-zip-compressed" -> ZIP;
            case "application/msword", "application/vnd.ms-excel", "application/vnd.ms-powerpoint" -> BINARY;
            default -> ofFamily(type);
        };
    }

    // by the suffix of a media type (RFC 6839), the Office Open XML families, or the top-level type
    private static DocumentKind ofFamily(String type) {
        if (type.endsWith("+json")) {
            return JSON;
        }
        if (type.endsWith("+xml")) {
            return XML;
        }
        if (type.endsWith("+gzip")) {
            return GZIP;
        }
        if (type.endsWith("+zip")) {
            return ZIP;
        }
        if (type.startsWith("application/vnd.openxmlformats-officedocument.wordprocessingml.")) {
            return DOCX;
        }
        if (type.startsWith("application/vnd.openxmlformats-officedocument.spreadsheetml.")) {
            return XLSX;
        }
        if (type.startsWith("application/vnd.openxmlformats-officedocument.presentationml.")) {
            return PPTX;
        }
        if (type.startsWith("text/")) {
            return TEXT;
        }
        if (type.startsWith("image/") || type.startsWith("audio/") || type.startsWith("video/")
                || type.startsWith("font/") || type.startsWith("application/vnd.oasis.opendocument.")) {
            return BINARY;
        }
        return OTHER;
    }

    // by the first bytes: the signatures of the binary formats, then markup and JSON, then any text without a byte
    // only binary content has; an empty document is text
    private static DocumentKind sniffed(byte[] body) {
        if (starts(body, 0, "%PDF-")) {
            return PDF;
        }
        if (starts(body, 0, "\u0089PNG\r\n\u001a\n")) {
            return PNG;
        }
        if (starts(body, 0, "ÿØÿ")) {
            return JPEG;
        }
        if (starts(body, 0, "GIF87a") || starts(body, 0, "GIF89a")) {
            return GIF;
        }
        if (starts(body, 0, "RIFF") && starts(body, 8, "WEBPVP")) {
            return WEBP;
        }
        if (starts(body, 0, "\u001f\u008b\u0008")) {
            return GZIP;
        }
        if (starts(body, 0, "PK\u0003\u0004") || starts(body, 0, "PK\u0005\u0006")) {
            return zipped(body);
        }
        if (starts(body, 0, "þÿ") || starts(body, 0, "ÿþ")) {
            return TEXT;
        }
        return text(body);
    }

    private static DocumentKind text(byte[] body) {
        int length = Math.min(body.length, SNIFFED_BYTES);
        for (int i = 0; i < length; i++) {
            if (isBinaryByte(body[i])) {
                return BINARY;
            }
        }
        int start = starts(body, 0, "ï»¿") ? 3 : 0;
        while (start < length && " \t\r\n\f".indexOf(body[start]) >= 0) {
            start++;
        }
        String first = new String(body, start, Math.clamp(length - start, 0, 16), StandardCharsets.ISO_8859_1)
                .toLowerCase(Locale.ROOT);
        if (first.startsWith("<?xml")) {
            return XML;
        }
        if (isHtml(first)) {
            return HTML;
        }
        return first.startsWith("{") || first.startsWith("[") ? JSON : TEXT;
    }

    private static boolean isHtml(String first) {
        if (first.startsWith("<!--")) {
            return true;
        }
        for (String tag : HTML_STARTS) {
            // a tag ends at a space or at '>'
            if (first.startsWith(tag) && first.length() > tag.length()
                    && " >\t\r\n".indexOf(first.charAt(tag.length())) >= 0) {
                return true;
            }
        }
        return false;
    }

    // the bytes the WHATWG calls binary data
    private static boolean isBinaryByte(byte b) {
        return b >= 0 && b <= 0x08 || b == 0x0B || b >= 0x0E && b <= 0x1A || b >= 0x1C && b <= 0x1F;
    }

    // an Office Open XML document is a ZIP with [Content_Types].xml and a folder of its application; the names are
    // read from the directory at the end of the ZIP, and nothing is decompressed
    private static DocumentKind zipped(byte[] zip) {
        int end = endOfDirectory(zip);
        if (end < 0) {
            return ZIP;
        }
        int entries = Math.min(number(zip, end + 10, 2), ZIP_ENTRIES);
        int at = number(zip, end + 16, 4);
        boolean contentTypes = false;
        DocumentKind office = null;
        for (int i = 0; i < entries; i++) {
            int nameLength = nameLength(zip, at);
            if (nameLength < 0) {
                break;
            }
            String name = new String(zip, at + DIRECTORY_ENTRY_BYTES, nameLength, StandardCharsets.UTF_8);
            contentTypes |= name.equals("[Content_Types].xml");
            if (office == null) {
                office = application(name);
            }
            at += DIRECTORY_ENTRY_BYTES + nameLength + number(zip, at + 30, 2) + number(zip, at + 32, 2);
        }
        return contentTypes && office != null ? office : ZIP;
    }

    // the length of the name of the directory's entry at a place; -1 when no whole entry is there
    private static int nameLength(byte[] zip, int at) {
        if (at < 0 || at > zip.length - DIRECTORY_ENTRY_BYTES || !starts(zip, at, "PK\u0001\u0002")) {
            return -1;
        }
        int nameLength = number(zip, at + 28, 2);
        return nameLength > zip.length - at - DIRECTORY_ENTRY_BYTES ? -1 : nameLength;
    }

    private static DocumentKind application(String name) {
        if (name.startsWith("word/")) {
            return DOCX;
        }
        if (name.startsWith("xl/")) {
            return XLSX;
        }
        return name.startsWith("ppt/") ? PPTX : null;
    }

    // where the end of central directory record starts, or -1; a comment of at most 64 KiB may follow it
    private static int endOfDirectory(byte[] zip) {
        int last = zip.length - END_OF_DIRECTORY_BYTES;
        for (int at = last; at >= 0 && at >= last - LONGEST_COMMENT; at--) {
            if (starts(zip, at, "PK\u0005\u0006")) {
                return at;
            }
        }
        return -1;
    }

    // a little-endian number of a ZIP
    private static int number(byte[] bytes, int at, int length) {
        int number = 0;
        for (int i = length - 1; i >= 0; i--) {
            number = number << 8 | bytes[at + i] & 0xFF;
        }
        return number;
    }

    // whether the bytes at an offset are the characters of a signature, each one byte
    private static boolean starts(byte[] bytes, int offset, String signature) {
        if (bytes.length - offset < signature.length()) {
            return false;
        }
        for (int i = 0; i < signature.length(); i++) {
            if (bytes[offset + i] != (byte) signature.charAt(i)) {
                return false;
            }
        }
        return true;
    }
}
