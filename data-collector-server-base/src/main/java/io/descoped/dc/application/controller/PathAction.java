package io.descoped.dc.application.controller;


import java.util.Objects;
import java.util.function.ToIntFunction;

class PathAction {

    final PathParser templateParser;
    final ToIntFunction<PathHandler> pathHandler;

    private PathAction(PathParser templateParser, ToIntFunction<PathHandler> pathHandler) {
        this.templateParser = templateParser;
        this.pathHandler = pathHandler;
    }

    static PathAction of(PathParser templateParser, ToIntFunction<PathHandler> pathHandler) {
        return new PathAction(templateParser, pathHandler);
    }

    static PathAction empty() {
        return new PathAction(null, null);
    }

    boolean isEmpty() {
        return templateParser == null && pathHandler == null;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        PathAction that = (PathAction) o;
        return Objects.equals(templateParser, that.templateParser);
    }

    @Override
    public int hashCode() {
        return Objects.hash(templateParser);
    }
}
