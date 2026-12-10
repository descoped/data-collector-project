package io.descoped.dc.dsl.syntax;

import io.descoped.dc.dsl.api.Source;
import io.descoped.dc.dsl.auth.Auth;
import io.descoped.dc.dsl.auth.AuthFrom;
import io.descoped.dc.dsl.auth.OAuth;


/**
 * A line at the top of a specification, before its functions.
 */
public sealed interface Header extends Statement permits Topic, Parameter, Source, Auth, OAuth, AuthFrom {
}
