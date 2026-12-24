package com.ev.folio;

import org.junit.runner.*;
import org.junit.runner.notification.Failure;

/** Runs one test of one class, so each starts on a fresh pretend phone: One LooksTest smallLibrary */
public class One {
    public static void main(String[] a) throws Exception {
        Result r = new JUnitCore().run(Request.method(Class.forName("com.ev.folio." + a[0]), a[1]));
        for (Failure f : r.getFailures()) System.out.println("FAIL " + a[0] + " " + a[1] + ": " + f.getTrace());
        if (r.wasSuccessful()) System.out.println("PASS " + a[0] + " " + a[1]);
        System.exit(r.wasSuccessful() ? 0 : 1);
    }
}
