# Auto-add transactions (bank SMS & statements)

Settings → **Auto-add transactions** lets you pick how transactions get in:

| Mode | What happens |
|------|--------------|
| Off | Everything is entered manually (default) |
| Bank SMS | Bank alerts are read on the phone and queued in **Review transactions** |
| Statement import only | Use the CSV importer with your bank's statement |
| SMS + statement import | Both |

Nothing leaves the phone - SMS are parsed locally.

**Check for new messages** decides what runs in the background (`BackgroundCapture`):

| Choice | What runs |
|--------|-----------|
| As they arrive (default) | `BankSmsReceiver` - Android wakes the app briefly for each SMS |
| Every 1 / 3 / 6 / 12 / 24 h | The receiver is switched off; `SmsCheckWorker` reads new SMS from the inbox on that schedule, and again whenever the app is opened |

The Google Wallet listener is only enabled while *Google Wallet payments* is on and SMS are
picked up as they arrive. Android keeps an enabled notification listener connected all the time,
so it's switched off (not just ignored) whenever it isn't needed.

## How it works

1. `BankSmsReceiver` gets every incoming SMS.
2. `BankMessageRouter` finds the bank by sender id (only banks you selected).
3. `GenericMessageParser` extracts amount, currency, merchant, the card's last digits,
   debit/credit and ignores OTPs, declines, reminders and promos.
4. `CaptureProcessor` fills in the account, the category and the name, in that order (see
   *The card, the category, the name* below), flags possible duplicates of what you already
   entered manually and saves it for review (or adds it straight away if *Add without review*
   is on).

Google Wallet notifications (optional, `WalletNotificationListener`) go through the same steps; a
purchase seen in both an SMS and a Wallet notification within 15 minutes is captured once.

## Adding / fixing a bank

All banks live in
`feature/auto-capture/src/main/java/com/ivy/autocapture/parser/UaeBanks.kt`.

1. Add a `BankProfile` with an `id`, a display name and the SMS sender ids.
2. Add it to `UaeBanks.all`.
3. Add a few of its messages to
   `feature/auto-capture/src/test/.../BankMessageParserTest.kt` and run the tests. Keep the
   wording, but make up the card numbers, amounts, dates, references and shops: the repo is public.
4. Only if the generic parser gets it wrong, add a `MessagePattern` regex with named
   groups `amount`, `currency`, `merchant`, `last4` to the profile.

Without code changes you can also: enable **Other bank** and add any sender name,
or add extra sender names to an existing bank (Settings → bank → Edit), and use
**Test a message** to see how a message is understood.

## The card, the category, the name

Each step goes by the one before it, so the card counts most.

### The card

The links made in Settings → Auto-add → bank (`CardLink`) say which account a card's texts are about
(`CaptureLogic`):

| The text | Its account |
|---|---|
| Shows the card's last digits | The account linked with them. Some banks show 3 digits ("card ending \*234"): that's the card linked as 1234 |
| Shows digits no link has | The bank's *Everything else* account, if there is one, else it asks |
| Shows too few digits to tell two cards apart | It asks |
| Has no card number | The bank's *Everything else* account, or the only account linked to the bank |
| Is about a credit card, without its last digits | The bank's only credit card. With several: for a statement, the one that owes about that much or is due that day; for a payment, the one your other bank's text already sent it to, or the only one with exactly that much to pay; else the one with *Everything else* |
| Is from Google Wallet | Wallet doesn't name the bank, so the digits are looked up in the links of every bank |

Several cards can go to one account: a supplementary card shares the main card's limit and statement.
Asking means the item waits in review without an account. The one you choose there is remembered
as a link for that card (`CaptureProcessor.rememberCard`), and its other waiting items go to the
account too, so a new supplementary card, a second card or a replaced one is asked about once.

### The category

`PurchaseGuess.category` lets your past purchases at the shop vote. One counts more the more it's like
this one: on the same card, for about the same amount (fuel or a snack at a petrol station), recent, and
for the same account when it's a bill. Other shops of the chain (`EMARAT 1234 AL WAHA` and `Emarat -
Lakeside C-Stor`) and titles of yours that name the shop count less. Then what the card is used for
tips the balance: the same supermarket can be the family's shopping on one card and a business's stock
on another. For a shop you haven't been to, `ShopKind` reads what it sells from its name ("…
RESTAURANT", "… PHARMACY") and picks the category you keep such purchases in.

When less than 80% of the votes go to one category, the notification asks, with a button for it and the
next most likely (`CategoryChoiceReceiver`).

### The name

`PurchaseGuess.title` takes what you call such purchases of that category there, so a petrol station is
"Fuel" or "Snacks" depending on the category. The amount and the account a bill is for count most, then the
newest. Else it's your own name for the shop, else the bank's name made readable (`MerchantNames.tidy`:
`SNOWFLAKE ICE CREAM CO LLC` becomes `Snowflake Ice Cream`). Renaming one anywhere in the app (review
screen or transaction editor) teaches it.

### Recognising the shop

A detected transaction keeps the bank's own name for the shop in its **bank details**
(`transactions.bankDetails`), shown read-only in the transaction editor; the description stays free for
your own notes. `MerchantNames.key` reduces that name to what identifies the shop (`snowflake ice
cream`): no locations, company types or store numbers, and nothing the payment company or the bank's app
puts in front (`TAP*`, `MOBN-`).

## Transfers between your own accounts

Paying a credit card or topping up a wallet sends two messages, one from each side:

| Money moves | Message from where it left | Message from where it arrived |
|---|---|---|
| Bank → credit card | DIB: "AED 1,234.56 has been debited … for Card Payment" | ADCB: "Your payment of AED 1234.56 against Credit Card … was received"; EI: "receipt of your payment of AED 345.67 …" (often the next day) |
| Bank card → Tabby Cash | DIB: "Online Purchase of AED 500.00 … from TABB*" | Tabby: "AED 500 was added to your account using card ending 1234" |

The parser marks the messages that read as transfers (`ParsedMessage.isTransfer`), and
`CaptureLogic.otherHalf` finds the other side: same amount, the other direction, another of
your accounts, up to 3 days apart (6 hours for a plain card charge joining a top-up).
`CaptureProcessor` keeps one transfer from the account the money left to the one it reached;
the second message is only marked as seen (`MERGED`). If one side was already added on its own,
that transaction becomes the transfer. The two sides are always worded differently, so the same words
twice are two payments, for example of the same amount to two cards.

One message is enough when it says where the money went (`CaptureProcessor.knownTransfer`):

- A Tabby top-up names the card it came from, so it's a transfer straight away when that card is linked.
- Your bank's "card payment" doesn't name the card, but you pay a card what it says is due. So it goes to the only
  card with exactly that much to pay (`CardBillPlanner.cardPaid`): its planned bill, what's left of its last
  statement, or everything owed on it. The card's bank can show the last days' purchases late, so what was owed
  before each purchase of the last 3 days counts too. The card's own text joins the transfer when it comes.

A card payment that fits no card, or more than one, waits in review (as a transfer with the other account to
pick) until the other side arrives, instead of being added as a spend.

Tabby messages only count when they move money in Tabby Cash (spends, top-ups, money sent or
received). Pay-later orders, reminders and requests to confirm are skipped: the instalments
show up on the card that pays them.

## Card bills

A card's statement text isn't a transaction. `CardBillParser` reads the card, the total due, the
minimum, the due date and the late fee when the text names it, from any bank, with one list of
wordings (`StatementWordings`): ADCB's billing alert ("Cr.Card XXX1234 Billing alert: Total due …
AED1,234.56. Due date Oct 30 2026; Pay min. AED100.00 by due date to avoid AED241.50 late fees") and
Emirates Islamic's mini statement ("Minimum Amount Due: AED 100.00 Amount to be paid to avoid charges:
AED 345.67 Due Date: 25/11/2026") so far. A new bank's wording goes in that list with a test, and
`StatementWordings.VERSION` goes up: the app then reads the statements of the last five weeks again,
once (`SmsInboxScanner.catchUpCardStatements`). A text that names the card by its first digits
("Card Starting: 512345") is for the bank's only credit card, or the one it fits when there are several
(see *The card* above).
`CardBillPlanner` turns it into a one-time planned
transfer into the linked card for the total due, due at noon on the due date, so it waits under
Upcoming. It's paid from the account that paid this card last time (else the one that paid another
card, else the account picked last when adding a transaction), in the card's currency. The rule and
its pending transaction have ids made from the card and the due date, and planned bills are
remembered (`SharedPrefs.PLANNED_CARD_BILLS`), so reading the alert again, as a scan of the inbox
does, doesn't plan it twice or bring back one you deleted.

When auto-add adds a transfer into the card, `CardBillPlanner.onPayment` checks the card's pending
bill. A payment that covers what's left becomes the bill's payment (it gets the rule's id and the due
date it paid for, and the pending one and the rule are removed, as when paying by hand). A smaller
one lowers what's left and is noted in the description ("· Paid AED 500.00"). The alert can arrive
after the card was paid, so payments from up to 2 days before it count too. A new statement replaces
a bill that's still pending, since it includes what was left. Switch it off with *Card bills become
planned payments* in the auto-add settings.

What a card owes, by when, comes from `CardDues`, for its lines in the app, its note and its reminders:

- The last statement is what the card owed on its last statement day, less what's been paid since. It's due
  on the first due day after that. With nothing left it's cleared, however early it was paid.
- Everything else on the card is due with the next statement, a month later.
- The bank's statement text, planned as above, comes first: its total, its due date, and whether it's paid.
- The bank's statement can be without a purchase or a refund of its last days, so paying exactly what's left
  without some of the last 3 days' clears it too.
- An amount owed typed in on the card ("Adjust balance") after the statement day counts on the statement,
  unless that's paid already. When it was spent isn't known.
- Without a statement day, everything owed is due on the next due day.

`CardStatements` reads the card's transactions for it on the phone, and the Windows app reads them from the
backup (`Ledger`), with the same `CardDues`.

`MissedPayment` estimates what missing the next payment would add: the late fee, unless the minimum is paid,
and a month's interest. A planned bill keeps what its text said (`CardBillTermsStore`: total, minimum, late
fee). Otherwise it's the published costs of the bank the card is linked with (`BankProfile.cardCosts`, through
`LinkedCardCosts`).

## To do

- Sort every message into a kind first (purchase, refund, money received, transfer, card
  payment, reminder or statement, information only) instead of keyword lists.
- Cash: ATM withdrawals and cash deposits could become transfers to and from a Cash account
  the way you recorded them last time.
