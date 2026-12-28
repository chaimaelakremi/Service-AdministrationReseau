import unittest

from app.kpis import ALL_STAGES, complete_stages, summarize, win_rate


class KpisTest(unittest.TestCase):
    def test_empty_pipeline(self):
        result = summarize(complete_stages([]), customers=0, average_cycle_days=None)
        self.assertEqual(result["openValue"], 0)
        self.assertIsNone(result["winRate"])
        self.assertIsNone(result["averageDealSize"])

    def test_stages_keep_pipeline_order(self):
        stages = complete_stages([("WON", 1, 10.0), ("PROSPECTING", 2, 20.0)])
        self.assertEqual(tuple(s.stage for s in stages), ALL_STAGES)

    def test_summary(self):
        stages = complete_stages(
            [
                ("PROPOSAL", 2, 100_000.0),
                ("NEGOTIATION", 1, 40_000.0),
                ("WON", 3, 90_000.0),
                ("LOST", 1, 15_000.0),
            ]
        )
        result = summarize(stages, customers=7, average_cycle_days=12.345)
        self.assertEqual(result["openOpportunities"], 3)
        self.assertEqual(result["openValue"], 140_000)
        self.assertEqual(result["weightedValue"], 80_000)
        self.assertEqual(result["winRate"], 0.75)
        self.assertEqual(result["averageDealSize"], 30_000)

    def test_win_rate_ignores_open_deals(self):
        self.assertIsNone(win_rate(0, 0))
        self.assertEqual(win_rate(0, 4), 0)


if __name__ == "__main__":
    unittest.main()
