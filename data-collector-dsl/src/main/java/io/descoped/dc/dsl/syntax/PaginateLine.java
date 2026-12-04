package io.descoped.dc.dsl.syntax;

/**
 * A line of a paginate, before its call.
 */
public sealed interface PaginateLine extends Statement permits Cursor, UntilNull, UntilExpression, ReadAhead,
        KeepPages {
}
