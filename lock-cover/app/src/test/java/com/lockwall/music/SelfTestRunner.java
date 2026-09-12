package com.lockwall.music;

/**
 * Runs the same checks as {@link SelfTest#main} under Gradle (`./gradlew :app:testDebugUnitTest`).
 * Keeping one implementation means the manual build script and Android Studio test the same thing.
 */
public class SelfTestRunner {

    @org.junit.Test
    public void pureLogicChecksPass() {
        SelfTest.Result r = SelfTest.runAll();
        if (r.failures != 0) {
            throw new AssertionError(r.failures + " of " + r.checks + " checks failed:\n" + r.report);
        }
        System.out.println("SelfTestRunner: " + r.checks + " checks passed");
    }
}
