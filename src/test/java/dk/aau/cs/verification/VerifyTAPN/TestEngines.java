package dk.aau.cs.verification.VerifyTAPN;

/** For tests in other packages: which engine binary verifypn and verifydtapn run. Each setter returns the path it replaced. */
public final class TestEngines {

    private TestEngines() {}

    public static String setVerifyPNPath(String path) {
        String before = VerifyPN.verifypnpath;
        VerifyPN.verifypnpath = path;
        return before;
    }

    public static String setVerifyDTAPNPath(String path) {
        String before = VerifyDTAPN.verifydtapnpath;
        VerifyDTAPN.verifydtapnpath = path;
        return before;
    }
}
