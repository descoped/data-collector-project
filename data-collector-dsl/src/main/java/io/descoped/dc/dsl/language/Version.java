package io.descoped.dc.dsl.language;

/**
 * The version of a feature of the language: a major and a minor number. A minor version only adds to the major it
 * belongs to, so a text written for {@code api 1.0} reads on a server that has {@code api 1.3}; a major version may
 * change or remove what the one before it had, so a text for {@code api 1} does not read on a server that has only
 * {@code api 2}.
 *
 * @param major the major number, 1 or more
 * @param minor the minor number, 0 or more
 */
public record Version(int major, int minor) implements Comparable<Version> {

    /**
     * Creates a version.
     *
     * @param major the major number, 1 or more
     * @param minor the minor number, 0 or more
     * @throws IllegalArgumentException if a number is out of its range
     */
    public Version {
        if (major < 1 || minor < 0) {
            throw new IllegalArgumentException("a version is a major of 1 or more and a minor of 0 or more: " + major
                    + "." + minor);
        }
    }

    /**
     * The first version of a major: its minor is 0.
     *
     * @param major the major number
     * @return the version
     */
    public static Version of(int major) {
        return new Version(major, 0);
    }

    /**
     * Reads a version as {@link #toString()} or {@link #written()} gives it: {@code 1} or {@code 1.2}.
     *
     * @param text the text
     * @return the version
     * @throws IllegalArgumentException if the text is not a version
     */
    public static Version parse(String text) {
        int dot = text.indexOf('.');
        try {
            return dot < 0 ? of(Integer.parseInt(text)) : new Version(Integer.parseInt(text.substring(0, dot)),
                    Integer.parseInt(text.substring(dot + 1)));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("not a version: a major, and a dot and a minor when it is not 0", e);
        }
    }

    /**
     * Whether a text that asks for a version reads on a server of this version: the majors are the same, and this
     * minor is the one asked for or a later one.
     *
     * @param asked the version a text asks for
     * @return {@code true} when this version reads it
     */
    public boolean reads(Version asked) {
        return major == asked.major && minor >= asked.minor;
    }

    /**
     * The version as a text writes it: the major alone when the minor is 0 ({@code 1}), else both ({@code 1.2}).
     *
     * @return the text
     */
    public String written() {
        return minor == 0 ? Integer.toString(major) : major + "." + minor;
    }

    /**
     * Orders by the major, then the minor.
     *
     * @param other the other version
     * @return as {@link Comparable#compareTo(Object)}
     */
    @Override
    public int compareTo(Version other) {
        return major != other.major ? Integer.compare(major, other.major) : Integer.compare(minor, other.minor);
    }

    /**
     * The version with both numbers: {@code 1.0}.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return major + "." + minor;
    }
}
