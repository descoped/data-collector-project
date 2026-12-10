package io.descoped.dc.core.credential;

import io.descoped.dc.api.model.Secret;
import io.descoped.dc.api.model.Specification;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Every {@code secret 'name'} of a specification, with its place in the model: the components of its records by name,
 * a map's entries by key and a list's by index ({@code functions[page].headers[X-Key][0]}). The model is read whole,
 * each record by its components, so that no value a later record adds passes by unseen.
 */
public final class SecretPlaces {

    private static final String MODEL = Specification.class.getPackageName();

    private SecretPlaces() {
    }

    /**
     * A secret and its place.
     *
     * @param place where the value is in the model
     * @param name  the name of the secret, never its value
     */
    public record Place(String place, String name) {

        /**
         * Creates the place.
         *
         * @param place where
         * @param name  the name
         * @throws NullPointerException if an argument is {@code null}
         */
        public Place {
            Objects.requireNonNull(place, "place");
            Objects.requireNonNull(name, "name");
        }
    }

    /**
     * The secrets of a specification, in the order of the model.
     *
     * @param model the model
     * @return the secrets with their places
     */
    public static List<Place> of(Specification model) {
        List<Place> places = new ArrayList<>();
        walk(model, "", places);
        return List.copyOf(places);
    }

    private static void walk(Object node, String place, List<Place> places) {
        switch (node) {
            case null -> {
                // nothing here
            }
            case Secret(var name) -> places.add(new Place(place, name));
            case Map<?, ?> map -> map.forEach((key, value) -> walk(value, place + "[" + key + "]", places));
            case List<?> list -> {
                for (int i = 0; i < list.size(); i++) {
                    walk(list.get(i), place + "[" + i + "]", places);
                }
            }
            case Record part when inModel(part) -> {
                for (RecordComponent component : part.getClass().getRecordComponents()) {
                    walk(read(component, part), place.isEmpty() ? component.getName()
                            : place + "." + component.getName(), places);
                }
            }
            default -> {
                // a text, a number, a duration or a constant holds no value
            }
        }
    }

    // a record of the model: of its root package or of the package of one of its features
    private static boolean inModel(Record part) {
        String packageName = part.getClass().getPackageName();
        return packageName.equals(MODEL) || packageName.startsWith(MODEL + ".");
    }

    private static Object read(RecordComponent component, Record owner) {
        try {
            return component.getAccessor().invoke(owner);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException("The component " + component.getName() + " of "
                    + owner.getClass().getSimpleName() + " cannot be read", e);
        }
    }
}
