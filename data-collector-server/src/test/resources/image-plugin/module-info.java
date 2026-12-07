// A plug-in that CI mounts on a built image, and that a test of the server loads: one function, probe.version().
module ci.probe {
    requires io.descoped.dc.api;

    provides io.descoped.dc.api.function.FunctionProvider with ci.probe.Probe;
}
