import unittest
from backend.entitlements import allocate


def pack(n, start=None, end=None):
    return dict(units=n, periodStart=start, periodEnd=end)


class PeriodTests(unittest.TestCase):
    def test_expiry_and_prepayment(self):
        receipts = [pack(10, "2026-12-01", "2026-12-31"), pack(5)]
        days = ["2026-12-01"] + ["2026-12-31"] * 5
        end = allocate(receipts, days, "2026-12-31")
        self.assertEqual(end["remainingUnits"], 9)
        after = allocate(receipts, days, "2027-01-01")
        self.assertEqual((after["remainingUnits"], after["expiredUnits"]), (5, 4))
        later = allocate(receipts, days + ["2027-01-01"], "2028-01-01")
        self.assertEqual((later["prepaidUnits"], later["expiredUnits"]), (4, 4))

    def test_future_and_uncovered(self):
        receipts = [pack(1, "02", "03")]
        self.assertEqual(allocate(receipts, [], "01")["futureUnits"], 1)
        for day in ("01", "04", None):
            self.assertEqual(allocate(receipts, [day], "02")["unmatchedUnits"], 1)
        self.assertEqual(allocate(receipts, ["02", "03"], "04")["unmatchedUnits"], 1)

    def test_overlapping_and_backdated(self):
        receipts = [pack(1, "01", "10"), pack(1, "02", "03"), pack(2)]
        result = allocate(receipts, ["10", "02"], "11")
        self.assertEqual(result["prepaidUnits"], 2)
        self.assertEqual(result["expiredUnits"], 0)
        self.assertEqual(allocate(receipts, ["10"], "11")["expiredUnits"], 1)
