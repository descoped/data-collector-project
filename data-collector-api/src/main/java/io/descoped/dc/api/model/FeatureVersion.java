package io.descoped.dc.api.model;

/**
 * The version of a feature of the language that a specification uses, or that dc has: a major and a minor number. A
 * minor version only adds to its major, so a specification for {@code api 1.0} runs where dc has {@code api 1.3}; a
 * major version may change or remove what the one before had, so one for {@code api 1} does not run where dc has only
 * {@code api 2}.
 *
 * @param major the major number, 1 or more
 * @param minor the minor number, 0 or more
 */
public record FeatureVersion(int major, int minor) {

    /**
     * Creates a version.
     *
     * @param major the major number, 1 or more
     * @param minor the minor number, 0 or more
     * @throws IllegalArgumentException if a number is out of its range
     */
    public FeatureVersion {
        if (major < 1 || minor < 0) {
            throw new IllegalArgumentException("a version is a major of 1 or more and a minor of 0 or more");
        }
    }

    /**
     * The first version of a major: its minor is 0.
     *
     * @param major the major number
     * @return the version
     */
    public static FeatureVersion of(int major) {
        return new FeatureVersion(major, 0);
    }

    /**
     * Whether a specification that asks for a version runs where dc has this one: the majors are the same, and this
     * minor is the one asked for or a later one.
     *
     * @param asked the version a specification asks for
     * @return {@code true} when this version reads it
     */
    public boolean reads(FeatureVersion asked) {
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
     * The version with both numbers: {@code 1.0}.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return major + "." + minor;
    }
}
