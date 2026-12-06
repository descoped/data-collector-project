/**
 * How hard dc presses a host: the host limiter, which every attempt of every request passes.
 * <p>
 * A {@link io.descoped.dc.core.limits.Controller} holds the decisions for one host (one budget key): how many requests
 * may be in flight at once, the spacing between two starts, a pause the host asked for and a block. It is told what
 * each answer was ({@link io.descoped.dc.core.limits.Sample}, its {@link io.descoped.dc.core.limits.Outcome}, which
 * {@link io.descoped.dc.core.limits.Outcomes} decides) and that time passed, and answers each time with a
 * {@link io.descoped.dc.core.limits.Decision}, clamped to the {@link io.descoped.dc.core.limits.Caps} that hold for the
 * host. It has no threads, no clock and no I/O of its own: the time is a value given on every call (from
 * {@code System.nanoTime()} in a run, a virtual clock in a test), the jitter comes from the random it is built with,
 * and every constant is in {@link io.descoped.dc.core.limits.Defaults}.
 * <p>
 * The {@code Gate} of a host is the one concurrent part: it hands out places and start times, in the order the
 * attempts come, and applies each decision at once. {@link io.descoped.dc.core.limits.HostLimiters} holds the gates by
 * host, one registry shared by the server's tasks; a run sees it as its {@link io.descoped.dc.core.limits.RunLimits}.
 * Not exported.
 */
package io.descoped.dc.core.limits;
