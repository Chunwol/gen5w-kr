"""Runtime policy tests for V039 wireless AA AP credentials, GPM USB guard, AaFirewall, and drivelog."""
from pathlib import Path
import subprocess
import repo_tmp as tempfile

ROOT = Path(__file__).resolve().parents[1]


def test_relay_coordinator_and_ap_profiles_runtime():
    subprocess.run(['python', str(ROOT / 'tests/relay_coordinator_integration.py')], check=True)
    subprocess.run(['python', str(ROOT / 'tests/wireless_bridge_integration.py')], check=True)
    with tempfile.TemporaryDirectory(dir=ROOT / 'tests') as temporary:
        tmp = Path(temporary)
        (tmp / 'kr/gen5w/diag').mkdir(parents=True, exist_ok=True)
        (tmp / 'kr/gen5w/diag/SafeDiagnostic.java').write_text(
            'package kr.gen5w.diag; public class SafeDiagnostic { public static void failure(String s, Throwable t) {} }',
            encoding='utf-8')
        (tmp / 'ApProfilesAaTest.java').write_text(r'''
import kr.gen5w.hotspot.ApProfiles;
public class ApProfilesAaTest {
    static void check(boolean ok, String m) { if (!ok) throw new AssertionError(m); }
    static class Port implements ApProfiles.Port {
        int apState = ApProfiles.DISABLED, apMode = 0, enables;
        ApProfiles.Profile enabledProfile;
        public void lock(ApProfiles.Guard g) throws Exception { g.check(); }
        public void unlock() {}
        public ApProfiles.Profile configuration() {
            return new ApProfiles.Profile("gen_ssid", "gen_key_12", "cp_ssid", "cp_key_123",
                    "aa_conn_ssid", "aa_conn_key_12", 0);
        }
        public int state() { return apState; }
        public int mode() { return apMode; }
        public void disable() { apState = ApProfiles.DISABLED; }
        public void enable(ApProfiles.Profile desired) {
            enables++; enabledProfile = desired;
            apState = ApProfiles.ENABLED; apMode = ApProfiles.CONNECTIVITY;
        }
        public void transitionDone(boolean ok) {}
        public long now() { return 1000L; }
        public void pause() {}
    }
    public static void main(String[] args) throws Exception {
        ApProfiles profiles = new ApProfiles();
        Port port = new Port();
        profiles.ensureAa(port, new ApProfiles.Guard() { public void check() {} });
        check(port.enables == 1 && port.enabledProfile != null
                && "aa_conn_ssid".equals(port.enabledProfile.carplaySsid)
                && "aa_conn_key_12".equals(port.enabledProfile.carplayKey)
                && "aa_conn_ssid".equals(port.enabledProfile.connectivitySsid)
                && "aa_conn_key_12".equals(port.enabledProfile.connectivityKey),
                "AA AP must select ConnectivitySSID/ConnectivityPSK");
        profiles.ensureAa(port, new ApProfiles.Guard() { public void check() {} });
        check(port.enables == 1, "AA AP that this process started with the Connectivity pair is kept");
        ApProfiles other = new ApProfiles();
        Port restored = new Port();
        restored.apState = ApProfiles.ENABLED; restored.apMode = ApProfiles.CONNECTIVITY;
        other.ensureAa(restored, new ApProfiles.Guard() { public void check() {} });
        check(restored.enables == 1 && "aa_conn_ssid".equals(restored.enabledProfile.carplaySsid),
                "an AP already up in mode 2 with unknown credentials (stock boot restore) is restarted with the Connectivity pair");
        System.out.println("PASS ApProfiles AA runtime");
    }
}
''', encoding='utf-8')
        subprocess.run(['javac', '--release', '8', '-d', str(tmp),
                        str(tmp / 'kr/gen5w/diag/SafeDiagnostic.java'),
                        str(ROOT / 'packages/wireless-bridge/src/kr/gen5w/hotspot/ApProfiles.java'),
                        str(tmp / 'ApProfilesAaTest.java')], check=True)
        subprocess.run(['java', '-cp', str(tmp), 'ApProfilesAaTest'], check=True)


def test_gpm_usb_guard_and_aa_firewall_runtime():
    with tempfile.TemporaryDirectory(dir=ROOT / 'tests') as temporary:
        tmp = Path(temporary)
        subprocess.run(['javac', '--release', '8', '-d', str(tmp),
                        str(ROOT / 'packages/wireless-bridge/src/kr/gen5w/hotspot/AaFirewall.java'),
                        str(ROOT / 'packages/wireless-bridge/test/AaFirewallTest.java')], check=True)
        subprocess.run(['java', '-cp', str(tmp), 'AaFirewallTest'], check=True)


def test_drive_log_captures_projection_tags_without_sed_or_fatal_snapshot():
    source = (ROOT / 'tools/portable/drivelog.sh').read_text(encoding='utf-8')
    for tag in ('AAProjection:V', 'GalReceiver:V', 'GPM:V'):
        assert tag in source
    for command in ('iptables -S', 'ip addr', 'dumpsys wifi'):
        assert command in source
    # The command, not the substring: "gen5w_elapsed " ends in "sed " and failed this check from 0.3.119 on.
    import re
    code = '\n'.join(line for line in source.splitlines() if not line.lstrip().startswith('#'))
    assert not re.search(r'(^|[\s|;&(`])sed(\s|$)', code), 'V039 toolbox lacks sed'
    assert 'dl_snapshot' in source and 'exit 2' not in source.split('dl_snapshot "$DL_DIR', 1)[1].splitlines()[0]


if __name__ == '__main__':
    test_relay_coordinator_and_ap_profiles_runtime()
    test_gpm_usb_guard_and_aa_firewall_runtime()
    test_drive_log_captures_projection_tags_without_sed_or_fatal_snapshot()
    print('aa wireless policy tests passed')
