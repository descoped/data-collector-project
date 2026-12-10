package io.descoped.dc.dsl.syntax;

import io.descoped.dc.dsl.api.Accept;
import io.descoped.dc.dsl.api.Body;
import io.descoped.dc.dsl.api.FetchWith;
import io.descoped.dc.dsl.api.HeaderLine;
import io.descoped.dc.dsl.api.Part;
import io.descoped.dc.dsl.api.Retry;
import io.descoped.dc.dsl.api.SignedBy;
import io.descoped.dc.dsl.auth.RequestAuth;


/**
 * A line of a request, before its steps.
 */
public sealed interface RequestLine extends Statement permits HeaderLine, RequestAuth, SignedBy, FetchWith, Body, Part,
        Retry, Accept {
}
