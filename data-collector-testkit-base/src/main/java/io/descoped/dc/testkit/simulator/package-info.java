/**
 * Simulated sources, which a plug-in's tests and a specification's tests run dc against instead of a real service:
 * {@link io.descoped.dc.testkit.simulator.ScriptedSource}, which a test scripts for one case, the interface every
 * simulated source has ({@link io.descoped.dc.testkit.simulator.SimulatedSource}, with
 * {@link io.descoped.dc.testkit.simulator.SourceExchange}), and {@link io.descoped.dc.testkit.simulator.SourceHost},
 * which serves them on the loopback address. A plug-in builds the simulator of the
 * product it reads on these, in its own tests.
 * <p>
 * This package is stable, as the kit is.
 */
package io.descoped.dc.testkit.simulator;
