import unittest

from iphone import choose


class SimulatorSelection(unittest.TestCase):
    def test_prefers_current_runtime_and_air(self):
        def phone(name):
            return {"udid": name, "name": name, "isAvailable": True}

        prefix = "com.apple.CoreSimulator.SimRuntime."
        devices = {
            prefix + "iOS-27-1": [phone("iPhone Duo")],
            prefix + "iOS-27-2": [phone("iPad Pro"), phone("iPhone Air"), phone("iPhone 18 Pro")],
            prefix + "iOS-27-3": [dict(phone("iPhone Air"), isAvailable=False)],
            prefix + "watchOS-27-3": [phone("iPhone Watch Fixture")],
        }
        self.assertEqual(choose(devices), "iPhone Air")
        del devices[prefix + "iOS-27-2"]
        self.assertEqual(choose(devices), "iPhone Duo")
        devices[prefix + "iOS-27-10"] = [phone("iPhone 18")]
        self.assertEqual(choose(devices), "iPhone 18")

    def test_no_available_iphone_fails(self):
        with self.assertRaisesRegex(SystemExit, "No available iPhone"):
            choose({"com.apple.CoreSimulator.SimRuntime.iOS-27-2": [
                {"name": "iPhone Air", "isAvailable": False, "udid": "unavailable"},
                {"name": "iPad Pro", "isAvailable": True, "udid": "ipad"},
            ]})


if __name__ == "__main__":
    unittest.main()
