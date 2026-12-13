/**
 * The journey of the language's {@code journey} feature: its run in a browser
 * ({@link io.descoped.dc.core.journey.JourneyRun}) or by requests ({@link io.descoped.dc.core.journey.ApiJourneyRun}),
 * each the start of its specification, which the engine calls through {@link io.descoped.dc.core.engine.StartRun}, and
 * its checks ({@link io.descoped.dc.core.journey.JourneyChecks}, with the codes of
 * {@link io.descoped.dc.core.journey.JourneyCodes}), which the compile calls. It takes from {@code engine} (the
 * requests, the stream, the settings), from {@code api}, whose steps a journey by requests runs on its last
 * answer, from {@code auth}, whose logins a journey in a browser gives their session, and from {@code value}'s
 * {@code HiddenValues}; only {@code ModelEngine}, which puts a run together in {@code executor}, and the compile
 * name it. Not exported.
 */
package io.descoped.dc.core.journey;
