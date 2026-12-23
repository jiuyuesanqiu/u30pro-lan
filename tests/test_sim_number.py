"""Run the actual SIM observer against a fake provider, without a phone."""
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path


class SimNumberTest(unittest.TestCase):
    @unittest.skipUnless(shutil.which('javac') and shutil.which('java'), 'host JDK required')
    def test_active_slot_and_late_results(self):
        source = Path(__file__).resolve().parents[1] / 'gateway/voice/SimNumber.java'
        code = """
package one.u30.voice;
import java.util.concurrent.CountDownLatch;
class Probe {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    static String row(String card, String carrier, String ims) {
        return "Row: 0 _id=17, sim_id=0, number=" + card
            + ", phone_number_source_carrier=" + carrier + ", phone_number_source_ims=" + ims;
    }
    static String waitFor(SimNumber sim, int id, long now) throws Exception {
        for (int i=0; i<500; i++) {
            String value = sim.poll(id, now);
            if (value != null) return value;
            Thread.sleep(2);
        }
        throw new AssertionError();
    }
    public static void main(String[] args) throws Exception {
        String a = "+12025550101", b = "2025550102";
        check(a.equals(SimNumber.parse(row("+1 (202) 555-0101", "NULL", ""), 17)));
        check(b.equals(SimNumber.parse(row(a, b, ""), 17)));
        check(b.equals(SimNumber.parse(row("", "NULL", b), 17)));
        check("unknown".equals(SimNumber.parse(row(a, a, a), 18)));
        check("unknown".equals(SimNumber.parse(row(a, a, a).replace("sim_id=0", "sim_id=1"), 17)));
        check("unknown".equals(SimNumber.parse(row("0000000000", "1234567890123456", "*123#"), 17)));
        CountDownLatch release = new CountDownLatch(1);
        SimNumber sim = new SimNumber(id -> {
            if (id == 17) { release.await(); return a; }
            if (id == 18) return b;
            throw new java.io.IOException();
        });
        check("unknown".equals(sim.poll(17, 0)));
        check("unknown".equals(sim.poll(18, 1)));
        release.countDown();
        check(b.equals(waitFor(sim, 18, 2)));
        check(sim.poll(18, 3) == null);
        check("absent".equals(sim.poll(SimNumber.ABSENT, 4)));
        check("unavailable".equals(sim.poll(SimNumber.UNAVAILABLE, 5)));
        check("unknown".equals(sim.poll(17, 6)));
        check(a.equals(waitFor(sim, 17, 7)));
        check("unknown".equals(sim.poll(19, 8)));
        check("unknown".equals(waitFor(sim, 19, 9)));
    }
}
"""
        with tempfile.TemporaryDirectory() as tmp:
            probe = Path(tmp) / 'Probe.java'
            probe.write_text(code)
            subprocess.run(['javac', '--release', '8', '-d', tmp, source, probe], check=True)
            subprocess.run(['java', '-cp', tmp, 'one.u30.voice.Probe'], check=True, timeout=8)
