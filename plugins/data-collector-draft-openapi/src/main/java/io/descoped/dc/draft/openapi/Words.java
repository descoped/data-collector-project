package io.descoped.dc.draft.openapi;

import io.descoped.dc.api.draft.ApiOutline;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What of a document's text an outline may hold: a word (a name, an enum value, a number) of at most
 * {@value ApiOutline#MOST_WORD} characters, a path or a URL of at most {@value #MOST_PATH}, none with a character that
 * does not show. A text that is not one is left out where the outline can do without it, and refused where it cannot.
 */
final class Words {

    static final int MOST_PATH = 1000;
    // the most names a sentence of the reader lists, so that it stays within the outline's 300 characters
    static final int MOST_NAMED = 5;
    static final int MOST_LISTED = 120;
    // a title the draft may show: letters, digits, spaces and a few signs, nothing a terminal or an editor obeys
    private static final Pattern TITLE = Pattern.compile("[\\p{L}\\p{N} ._()/-]{1,80}");

    private Words() {
    }

    /** Whether a text is a word an outline holds. */
    static boolean word(String text) {
        return text != null && !text.isBlank() && text.length() <= ApiOutline.MOST_WORD && shows(text);
    }

    /** Whether a text is a path or a URL an outline holds. */
    static boolean path(String text) {
        return text != null && !text.isBlank() && text.length() <= MOST_PATH && shows(text);
    }

    /** Whether a text is a title the draft may show. */
    static boolean title(String text) {
        return text != null && !text.isBlank() && TITLE.matcher(text).matches();
    }

    /** The words of a list, the others left out. */
    static List<String> words(List<String> texts) {
        return texts.stream().filter(Words::word).toList();
    }

    /**
     * Names as a list in a sentence: at most {@value #MOST_NAMED} of them and {@value #MOST_LISTED} characters, at
     * least one, then "and n more", so that a sentence stays within the outline's bound.
     */
    static String listed(List<String> names) {
        StringBuilder listed = new StringBuilder();
        int shown = 0;
        for (String name : names) {
            if (shown == MOST_NAMED || shown > 0 && listed.length() + 2 + name.length() > MOST_LISTED) {
                break;
            }
            listed.append(shown == 0 ? "" : ", ").append(name);
            shown++;
        }
        return shown == names.size() ? listed.toString() : listed + " and " + (names.size() - shown) + " more";
    }

    /**
     * A name compared with the names that suggest a meaning: in lower case, without {@code _}, {@code -}, {@code .},
     * {@code $} and {@code @}.
     */
    static String normal(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[_.$@-]", "");
    }

    /**
     * What one item of a resource is called: the resource's name in the singular, as English makes most plurals.
     */
    static String singular(String name) {
        if (name.length() > 3 && name.endsWith("ies")) {
            return name.substring(0, name.length() - 3) + "y";
        }
        for (String ending : List.of("sses", "uses", "xes", "ches", "shes")) {
            if (name.length() > ending.length() && name.endsWith(ending)) {
                return name.substring(0, name.length() - 2);
            }
        }
        if (name.length() > 1 && name.endsWith("s") && !name.endsWith("ss")) {
            return name.substring(0, name.length() - 1);
        }
        return name;
    }

    // a control character, a line or paragraph separator, and a format character (a direction mark) do not show
    static boolean shows(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            int type = Character.getType(c);
            if (Character.isISOControl(c) || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR
                    || type == Character.FORMAT) {
                return false;
            }
        }
        return true;
    }
}
