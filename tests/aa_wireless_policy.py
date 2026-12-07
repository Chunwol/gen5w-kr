from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def test_android_candidate_has_a_dedicated_ap_path():
    source = (ROOT / "packages/wireless-bridge/src/kr/gen5w/wireless/WirelessBridge.java").read_text(encoding="utf-8")
    assert "TYPE_ANDROID_AUTO" in source
    assert "ensureAa" in source
    assert "android-auto" in source


def test_ap_profile_uses_connectivity_credentials_for_aa():
    source = (ROOT / "packages/wireless-bridge/src/kr/gen5w/hotspot/ApProfiles.java").read_text(encoding="utf-8")
    assert "connectivitySsid" in source
    assert "connectivityKey" in source
    assert "ensureAa" in source


def test_gpm_guard_targets_context_impl_and_preserves_aoap_exception():
    source = (ROOT / "tools/portable/adapters/src/kr/gen5w/portable/GpmAdapters.java").read_text(encoding="utf-8")
    assert "ContextImpl" in source
    assert "ContextWrapper.class.getDeclaredMethod(\"startService\"" not in source
    assert "PortableUsbPolicy.suppress" in source


def test_drive_log_captures_projection_tags_and_bounded_network_snapshot():
    source = (ROOT / "tools/portable/drivelog.sh").read_text(encoding="utf-8")
    for tag in ("AAProjection:V", "GalReceiver:V", "GPM:V"):
        assert tag in source
    for command in ("iptables -S", "ip addr", "dumpsys wifi"):
        assert command in source


if __name__ == "__main__":
    for name, fn in sorted(globals().items()):
        if name.startswith("test_"):
            fn()
    print("aa wireless policy tests passed")
