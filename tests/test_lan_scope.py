import pathlib
import unittest
ROOT = pathlib.Path(__file__).resolve().parents[1]

class LanScopeTests(unittest.TestCase):
    def test_gateways_only_bind_lan(self):
        gateway = (ROOT/'gateway/voice/Gateway.java').read_text()
        self.assertIn('listen(InetAddress.getByName("192.168.0.1"))', gateway)
        self.assertIn('!"br0".equals(ni.getName())', gateway)
        self.assertNotIn('127.0.0.1', gateway)
        self.assertNotIn('46011', gateway)
        self.assertIn('cardSubscription()==config.subscription', gateway)
    def test_ios_only_wifi(self):
        source = (ROOT/'app/ios/Sources/U30.swift').read_text()
        self.assertIn('"192.168.0.1"', source)
        self.assertIn('requiredInterfaceType = .wifi', source)
        self.assertNotIn('case hotspot, relay', source)
        self.assertIn('SecCertificateCopyData', source)
    def test_android_only_wifi(self):
        source = (ROOT/'app/android/src/Link.java').read_text()
        self.assertIn('"192.168.0.1"', source)
        self.assertIn('NetworkCapabilities.TRANSPORT_WIFI', source)
        self.assertIn('NetworkCapabilities.NET_CAPABILITY_NOT_VPN', source)
        self.assertIn('net.getSocketFactory().createSocket()', source)
        self.assertIn('MessageDigest.isEqual(pairing.cert', source)
        self.assertIn('chain[0].getEncoded()', source)
        self.assertNotIn('TRANSPORT_CELLULAR', source)

    def test_sms_checks_configured_subscription(self):
        source = (ROOT/'gateway/voice/sender/Dispatch.java').read_text()
        self.assertIn('getDefaultVoiceSubscriptionId() != subscription', source)
        self.assertIn('getSubscriptionId(0) != subscription', source)
        self.assertIn('ledger.contains(id)', source)
