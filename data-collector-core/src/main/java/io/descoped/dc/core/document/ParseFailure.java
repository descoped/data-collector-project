package io.descoped.dc.core.document;

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.xml.sax.SAXParseException;

import javax.xml.stream.Location;
import javax.xml.stream.XMLStreamException;

/**
 * A parser's failure as dc tells it: the class of the parser's exception and where in the document it failed, never
 * the parser's message, which may show a token, a name or a text of the document. A failure of a query language keeps
 * no parser's exception as its cause for the same reason.
 */
public final class ParseFailure {

    private ParseFailure() {
    }

    /**
     * The class of a parser's failure, and its line and column when the parser gives them.
     *
     * @param failure the parser's exception
     * @return such as {@code JsonParseException at line 1, column 12}
     */
    public static String of(Throwable failure) {
        return failure.getClass().getSimpleName() + at(failure);
    }

    private static String at(Throwable failure) {
        return switch (failure) {
            case JsonProcessingException json when json.getLocation() != null
                    && json.getLocation() != JsonLocation.NA -> place(json.getLocation().getLineNr(),
                    json.getLocation().getColumnNr());
            case SAXParseException sax -> place(sax.getLineNumber(), sax.getColumnNumber());
            case XMLStreamException stax when stax.getLocation() != null -> place(stax.getLocation());
            default -> "";
        };
    }

    private static String place(Location location) {
        return place(location.getLineNumber(), location.getColumnNumber());
    }

    private static String place(int line, int column) {
        if (line <= 0) {
            return "";
        }
        return " at line " + line + (column > 0 ? ", column " + column : "");
    }
}
