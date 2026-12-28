import unittest

from app.rules import build_messages, format_amount

OPPORTUNITY = {
    "title": "Migration cloud",
    "customerName": "Atlas Conseil",
    "customerEmail": "contact@atlas.ma",
    "ownerName": "Sara",
    "ownerEmail": "sara@crm.local",
    "amount": 80000.5,
    "stage": "PROPOSAL",
    "previousStage": "QUALIFICATION",
    "lostReason": None,
}


class RulesTest(unittest.TestCase):
    def test_new_customer_is_welcomed(self):
        [message] = build_messages("customer.created", {"name": "Atlas", "email": "contact@atlas.ma"})
        self.assertEqual(message.recipient, "contact@atlas.ma")
        self.assertIn("Atlas", message.subject)

    def test_stage_change_names_both_stages(self):
        [message] = build_messages("opportunity.stage_changed", OPPORTUNITY)
        self.assertIn("de Qualification à Proposition", message.body)

    def test_won_deal_notifies_owner_and_customer(self):
        messages = build_messages("opportunity.won", {**OPPORTUNITY, "stage": "WON"})
        self.assertEqual([m.recipient for m in messages], ["sara@crm.local", "contact@atlas.ma"])

    def test_lost_deal_without_reason(self):
        [message] = build_messages("opportunity.lost", {**OPPORTUNITY, "stage": "LOST"})
        self.assertIn("non précisé", message.body)

    def test_silent_events(self):
        self.assertEqual(build_messages("opportunity.updated", OPPORTUNITY), [])
        self.assertEqual(build_messages("customer.archived", {}), [])

    def test_missing_field_is_reported(self):
        with self.assertRaises(KeyError):
            build_messages("customer.created", {"name": "Atlas"})

    def test_amount_format(self):
        self.assertEqual(format_amount(80000.5), "80 000,50 MAD")


if __name__ == "__main__":
    unittest.main()
