# How to use Ivy Wallet UAE Edition

- [Getting started](#getting-started)
- [Adding transactions](#adding-transactions)
- [Transactions from bank SMS](#transactions-from-bank-sms)
- [Banks](#banks)
- [Card bills](#card-bills)
- [SEWA bills](#sewa-bills)
- [Planned payments, Tabby and Tamara](#planned-payments-tabby-and-tamara)
- [Reports and budgets](#reports-and-budgets)
- [Backups and moving to a new phone](#backups-and-moving-to-a-new-phone)
- [Other settings](#other-settings)
- [Something not working?](#something-not-working)

## Getting started

1. Open the app and pick your currency.
2. Add your accounts in the **Accounts** tab with the **+** button. For a credit card, tick **Credit card** and fill in
   the credit limit, the statement day (the last day your bank counts for a statement, 31 for the end of the month) and
   the payment due day. The card then shows how much of the limit you've used, and [what's due and when](#card-bills).
3. If you used the original Ivy Wallet, make a backup there (**Settings → Backup data**) and open it here with
   **Settings → Import data**. Import into an empty app, because importing adds to what's already there.

## Adding transactions

- Tap **+** at the bottom and choose income, expense or transfer. You can also swipe up from **+** for an expense,
  up and left for income, or up and right for a transfer.
- Paying a credit card is a transfer from your bank account to the card. The transfer screen shows what the card owes,
  and **Pay all** fills in the full amount.
- The quick-add shortcuts on the home screen come from what you add often. Tap one, check the amount and save. You can
  hide them in **Settings → Quick-add shortcuts**.
- To search, tap **Home** while you're already on the home screen. The search bar in the menu at the top right works
  too. Planned payments you haven't paid yet don't show up in search.

## Transactions from bank SMS

1. Go to **Settings → Auto-add transactions** and choose **Bank SMS** (or **SMS + statement import**). Allow SMS access
   when Android asks. On Android 13 or newer you may first need **Settings → Apps → Ivy Wallet UAE → ⋮ → Allow
   restricted settings**.
2. Under **My banks & cards**, turn on the banks you use. Only messages from those banks are read.
3. Type in your cards. Turning a bank on opens a window for this, and **Edit** opens it again later. Under **Add a card
   or account**:
   - **1. Which card or account at the bank?** Type its last 4 digits, or choose **Everything else** for the bank's
     other messages, like the ones about your current account.
   - **2. Which account in Ivy does it go to?** Pick it, then tap **Add**.

   Add as many as you like. There are no card numbers built into the app: it only knows the ones you type in, and they
   stay on your phone. You can also skip this step. Then a card's first purchase asks which account it goes to, and
   that's remembered.
4. New transactions wait in **Review transactions**. Open it from the notification, or from the menu at the top right
   (**Auto-add**). Check the name, category and account, then add or skip each one, or use **Add all**.
5. If you'd rather not check them first, turn on **Add without review**.
6. Tap **Add note** on the notification to write what the bank's text doesn't say, like the film you saw or what you
   ordered. It's saved as the transaction's description.
7. **Check for new messages** decides when the app looks: as they arrive, or every few hours so nothing runs in
   between.
8. **Scan last 30 days of SMS** picks up messages from before you turned this on.

A few things it does on its own:

- It fills in the account first, from the card, then the category, then the name. So if you use one card for the
  business and another at home, the same supermarket gets the right category on each.
- When you rename a shop (say "SNOWFLAKE ICE CREAM" to "Gelato") and pick a category, the next purchase from that
  shop gets the same name and category. The bank's original text stays under the transaction's bank details.
- Where one place sells different things, like fuel or snacks at Emarat, it goes by the amount too, even at another
  branch of the same chain. When it can't tell, the notification asks, with a button for each category.
- At a place you haven't been to, it goes by the name: a restaurant, a pharmacy or a supermarket gets the category you
  keep those in.
- When you pay a credit card, your bank's text about it is enough. The payment goes to the card with exactly that much
  to pay (its bill, or everything you owe on it), so you don't have to wait for the card's own text, which can take a
  day. If no card fits, or two do, it waits in **Review transactions** for the card's text, or for you to choose.
- When money moves between two of your own accounts, both banks send a message. The two become one transfer.
- Transactions that look like something you already entered are marked as possible duplicates.

### More than one card

- **A supplementary card** shares the main card's limit, so add its last 4 digits to the main card's account. An
  account can have as many cards as you like.
- **Two separate cards at one bank:** make a credit card account for each, and add each card by its last 4 digits.
- **A new or replaced card** doesn't need setting up. Its first purchase waits in **Review transactions** and asks
  which account it goes to. Choose it once: it's remembered, and the card's other waiting purchases go there too.
- **Texts that don't say which card it was**, like Emirates Islamic's payment and statement texts: with two cards, the
  app goes by the amount and the due date. When those don't tell, the text goes to the card you chose for
  **Everything else**, or a payment waits for you to choose.

### Google Wallet and statements

To also catch tap-to-pay payments, turn on **Google Wallet payments** and allow notification access. If the bank sends
an SMS for the same payment, it's only added once.

You can also import a bank statement with **Import bank statement (CSV)** on the same screen.

## Banks

DIB, ADCB, Emirates Islamic, Emirates NBD, Liv., First Abu Dhabi Bank, Mashreq / Neo, RAKBANK, Sharjah Islamic Bank,
Abu Dhabi Islamic Bank, Commercial Bank of Dubai, Wio, Ajman Bank, National Bank of Fujairah, Commercial Bank
International, HSBC, Citibank, Tabby and Tamara.

DIB, ADCB, Emirates Islamic, Tabby and ADIB's card purchases were tested with real messages. The others use a general
reader that handles the usual "AED 25.00 spent at …" style, but may miss some messages. **Other bank** lets you add any
sender name. **Test a message** shows how the app reads a message you paste in, and which account, category and name it
would get.

The app reads SMS, not the notifications of your bank's own app. If your bank offers to replace its SMS alerts with app
notifications, keep the SMS on.

## Card bills

A credit card says what's due and when, in the **Accounts** tab and at the top of the card's own page. Each bill is
named after the month it's due in:

- **Still to pay:** what's left of the last statement, and its due date. What you've bought since the statement day is
  below it on the card's page, as the next month's bill so far.
- **Paid:** "✓ December cleared · new purchases are due 25 Jan". It doesn't matter how early you paid it. However much
  you keep using the card, nothing is due before the next bill, and there's no reminder until then.

This goes by the card's statement day and payment due day, so set both: tap **Edit** on the card's page. Your bank's
statement says which day it closes on.

Under the bill to pay next, the card's page says about how much paying late would add: the late fee and a month's
interest. It uses the late fee your bank's statement text names, else the bank's published one. ADCB's, Emirates
Islamic's and ADIB's are built in, for cards you've added under **My banks & cards**.

### Statement texts

Most banks also text you each card statement: the amount due and the due date. When one arrives, the card shows the
bank's amount and date, and a planned payment into the card waits under **Upcoming** on the home screen until the due
date. It's paid from the account you paid that card from last time.

When your payment to the card comes in through auto-add, from your bank's text or the card's, the statement is marked
paid. A smaller payment lowers what's left. If you pay the card some other way, tap **Pay** on the planned payment
instead of adding a separate transfer.

The app reads ADCB's billing alerts and Emirates Islamic's mini statements so far. If your bank's statement texts aren't
picked up, [open an issue](https://github.com/12iqq/ivy-wallet/issues/new/choose) with one of them (numbers changed)
and I'll add its wording. Without a text, the card works out its statement from its transactions.

You can switch this off with **Card bills become planned payments** in the auto-add settings.

## SEWA bills

In **Reports**, tap **Set up** on **Utility bills** and turn on **Read SEWA bills from SMS**. Each bill then shows the
electricity, water and gas parts, the change since the last bill, and your averages. Bills are kept, and included in
backups, even after you delete the texts.

Turn on **Add bills as planned payments** to have each new bill wait under **Upcoming** until SEWA confirms the payment.

It's SEWA only for now. If you're in Dubai and want DEWA bills too,
[open an issue](https://github.com/12iqq/ivy-wallet/issues/new/choose) with one of DEWA's bill texts (numbers
changed) and I'll add it.

## Planned payments, Tabby and Tamara

- Open the menu at the top right, then **Planned payments**, to add rent, subscriptions and other regular payments.
  They show under **Upcoming** on the home screen. Tap **Pay** when you've paid.
- For Tabby or Tamara, tap **Split** on the Planned payments screen. Enter where you bought it, the total and the number
  of payments. The first payment is recorded now and the rest are added as planned payments.

## Reports and budgets

- Open the menu at the top right, then **Reports**. Switch between month and year, and between spending and income.
  Tap a category, in the ring or the list, to see only that category everywhere on the screen.
- Every chart says what it shows, with the amounts on the left and the days or months below. Tap it, or slide a finger
  along it, to see the exact amounts of a day or a month.
- **Recurring charges** lists subscriptions, bills and fees that come back every week, month, three months or year,
  with what they cost a month. Tap one to see its past charges. **Plan it** makes it a planned payment, and **Not
  recurring** hides it.
- Set budgets in the menu under **Budgets**. You get an alert when a budget reaches 80% and 100%.

## Backups and moving to a new phone

- **Settings → Automatic backup**: choose daily or weekly and pick a backup file. Pick one in Google Drive if you want
  it off the phone. **Back up now** saves one straight away.
- **Settings → Backup data** saves a backup file whenever you want.
- On a new phone, install the app and use **Settings → Import data** with your backup file.

The backup has your accounts, transactions, categories, budgets, planned payments, loans, tags and SEWA bills. It
doesn't have the auto-add setup (your banks and cards), your notification choices or the transaction look, so set those
again after importing.

Updating the app is different: it keeps everything, your settings too. Open the new APK and tap **Update**. Don't
uninstall the old version first, because that deletes what's on the phone.

The daily backup is also what the Windows app reads, so you can see your reports on your computer. Save it in Google
Drive, then click **Connect Google Drive** in the Windows app and choose it. The
[README](../README.md#on-your-computer) shows how to set it up.

## Other settings

- **Find duplicates** shows transactions with the same amount, account and day side by side, so you can delete the
  extra copy.
- **Transaction look** changes the account tag color, the text size of the account and category tags, and can put the
  account on the right.
- **Notifications** lets you choose which notifications you get: detected transactions, card payment reminders,
  budget alerts, the daily reminder and backup problems.

## Something not working?

[Open an issue](https://github.com/12iqq/ivy-wallet/issues) and describe what happened. If a bank message isn't read
correctly, paste the message and change your card number, balance and the amounts first.
