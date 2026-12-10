/**
 * The journey of the language's {@code journey} feature: its run ({@link io.descoped.dc.core.journey.JourneyRun}),
 * which the engine calls through {@link io.descoped.dc.core.engine.StartRun}, and its checks
 * ({@link io.descoped.dc.core.journey.JourneyChecks}, with the codes of
 * {@link io.descoped.dc.core.journey.JourneyCodes}), which the compile calls. It takes from {@code engine} (the
 * requests, the logins, the settings) and from {@code compile}'s shared {@code HiddenValues}; only {@code ModelEngine}
 * of the engine names it. Not exported.
 */
package io.descoped.dc.core.journey;
