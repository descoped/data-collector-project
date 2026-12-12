/**
 * The tests of the collector of Enhetsregisteret, a module of their own with no main code: they run the collector's
 * specifications with dc through the test kit alone, against answers recorded from the register, and in the live
 * tests against the register itself.
 */
open module io.descoped.dc.collectors.brreg.tests {

    requires io.descoped.dc.testkit;
    requires org.junit.jupiter.params;
    requires com.fasterxml.jackson.databind;

    // the soak run's record of the host limiter, an engine observer as a deployment adds one
    provides io.descoped.dc.api.observer.EngineObserver with io.descoped.dc.collectors.brreg.limits.LimitsObserver;
}
