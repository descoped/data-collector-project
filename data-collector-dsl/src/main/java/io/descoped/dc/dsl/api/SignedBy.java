package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

import java.util.List;

/**
 * <code>signed by provider.signer(name = argument, ...)</code>: a signer a deployment gives signs the request, in the
 * block of the source every request to the origin of its URL.
 *
 * @param span      where it is in the text
 * @param trivia    the comments and blank lines around it
 * @param provider  the name of the provider
 * @param signer    the name of the signer
 * @param arguments the arguments, in order
 */
public record SignedBy(Span span, Trivia trivia, Name provider, Name signer, List<SignerArgument> arguments)
        implements SourceLine, RequestLine {

    /**
     * Creates the node; the list is copied.
     *
     * @param span      where it is in the text
     * @param trivia    the comments and blank lines around it
     * @param provider  the name of the provider
     * @param signer    the name of the signer
     * @param arguments the arguments, in order
     */
    public SignedBy {
        arguments = List.copyOf(arguments);
    }
}
