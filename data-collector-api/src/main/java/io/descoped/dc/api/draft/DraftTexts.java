package io.descoped.dc.api.draft;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

// the checks of the texts an outline holds: a word (a name, an enum value, a number), a path or a URL, and a reader's
// own sentence, each without a character that does not show, which a terminal or an editor may obey
final class DraftTexts {

    static final int MOST_PATH = 1000;
    static final int MOST_SENTENCE = 300;

    private DraftTexts() {
    }

    static String word(String text, String what) {
        return checked(text, ApiOutline.MOST_WORD, what);
    }

    // the query parameter of a paging or a page size
    static String parameter(String parameter) {
        return word(parameter, "parameter");
    }

    // how a reader knows what it found
    static Found found(Found found) {
        return Objects.requireNonNull(found, "found");
    }

    static String optionalWord(String text, String what) {
        return text == null ? null : word(text, what);
    }

    static String path(String text, String what) {
        return checked(text, MOST_PATH, what);
    }

    static String optionalPath(String text, String what) {
        return text == null ? null : path(text, what);
    }

    static List<String> words(List<String> words, String what) {
        List<String> copy = list(words, what);
        copy.forEach(word -> word(word, what));
        return copy;
    }

    static List<String> sentences(List<String> sentences, String what) {
        List<String> copy = list(sentences, what);
        copy.forEach(sentence -> checked(sentence, MOST_SENTENCE, what));
        return copy;
    }

    // a field of an item: one property name or more
    static List<String> field(List<String> field, String what) {
        List<String> copy = words(field, what);
        if (copy.isEmpty()) {
            throw new IllegalArgumentException(what + " is empty");
        }
        return copy;
    }

    static List<String> optionalField(List<String> field, String what) {
        return field == null ? null : field(field, what);
    }

    static <T> List<T> list(List<T> list, String what) {
        Objects.requireNonNull(list, what);
        List<T> copy = new ArrayList<>(list.size());
        for (T element : list) {
            copy.add(Objects.requireNonNull(element, () -> what + " holds null"));
        }
        return Collections.unmodifiableList(copy);
    }

    // the message names what is wrong and never shows the text, which is the document's
    private static String checked(String text, int most, String what) {
        Objects.requireNonNull(text, what);
        if (text.isBlank()) {
            throw new IllegalArgumentException(what + " is blank");
        }
        if (text.length() > most) {
            throw new IllegalArgumentException(what + " is longer than " + most + " characters");
        }
        for (int i = 0; i < text.length(); i++) {
            if (!shows(text.charAt(i))) {
                throw new IllegalArgumentException(what + " holds a character that does not show, at " + i);
            }
        }
        return text;
    }

    // a control character, a line or paragraph separator, and a format character (a direction mark) do not show
    static boolean shows(char c) {
        int type = Character.getType(c);
        return !Character.isISOControl(c) && type != Character.LINE_SEPARATOR && type != Character.PARAGRAPH_SEPARATOR
                && type != Character.FORMAT;
    }
}
