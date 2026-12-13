/**
 * The journey of the language's {@code journey} feature: its run ({@link io.descoped.dc.core.journey.JourneyRun}),
 * which the engine calls through {@link io.descoped.dc.core.engine.StartRun}, and its checks
 * ({@link io.descoped.dc.core.journey.JourneyChecks}, with the codes of
 * {@link io.descoped.dc.core.journey.JourneyCodes}), which the compile calls. It takes from {@code engine} (the
 * requests, the logins, the settings) and from {@code value}'s {@code HiddenValues}; only {@code ModelEngine}, which
 * puts a run together in {@code executor}, names it. Not exported.
 */
package io.descoped.dc.core.journey;
