# DarkCoin user guide

DarkCoin is a wallet for spending at shops that take DarkCoin, and for sending money to other DarkCoin users.
**1 DC is always worth 1 €.** You can use it on the website or in the Android app; both show the same account.

- [Open an account](#open-an-account)
- [Your account number](#your-account-number)
- [Top up](#top-up)
- [Send money](#send-money)
- [Pay at a shop](#pay-at-a-shop)
- [Statement and receipts](#statement-and-receipts)
- [The Android app](#the-android-app)
- [Light and dark theme](#light-and-dark-theme)
- [Password and signed-in devices](#password-and-signed-in-devices)
- [Staying safe](#staying-safe)
- [Questions](#questions)

## Open an account

On the website choose **Open an account**, or in the app choose **Open account**. You give your name, your email and
a password of at least 10 characters.

- Use your **real full name**. People who send you money type your name, and DarkCoin checks it against the account.
  A nickname makes the check fail for them.
- After 10 wrong passwords within 15 minutes, signing in to that email is paused for 15 minutes.

## Your account number

You get an account number like **`DC47 1234 5678`**. Give it to anyone who wants to send you money, together with
your name. It is on the home page and in the app, with **Copy** and **Share** buttons.

The two digits after `DC` are check digits, like on a bank IBAN. If someone types one digit wrong, or swaps two, the
number is refused before anything is sent.

## Top up

**Top up** adds DC to your account with a card. You pay in euros and get exactly the same amount in DC: 20 € gives
20.00 DC. There is no fee from DarkCoin.

1. Choose **Top up**, enter the amount (between 1 € and 1,000 €), or tap 10, 20, 50, 100 or 250.
2. You go to Stripe's secure card page. DarkCoin never sees your card number.
3. When the payment is done you come back, and the coins are in your balance.

In the app the card page opens in your browser; tap **Back to the app** at the end.

If the server is in **test mode** (shown in yellow), no card is asked for and the coins are added straight away. Test
coins are for trying things out only.

## Send money

You need the other person's **account number** and their **name as it is on their account**.

1. Choose **Send money** (website) or the **Send** tab (app).
2. Type the account number. It is spaced out for you as you type.
3. Type the holder's name. DarkCoin checks it while you type:

   | You see | What it means | What to do |
   | --- | --- | --- |
   | Green: **name matches** | The account belongs to the name you typed. | Go on. |
   | Yellow: **close match**, with the real name | Nearly right (e.g. "Bob" for "Bob Builder", or a spelling difference). | Make sure it is the person you mean. |
   | Red: **name does not match**, with initials only | The account belongs to someone else. | Stop and check the number and the name with the person. |

   Greek and Latin spellings count as the same (Μαρία = Maria), and accents don't matter.
4. Enter the amount, and a reference if you like (the recipient sees it, up to 140 characters). The page shows your
   balance after the transfer.
5. Tap **Review transfer**. Nothing has been sent yet.
6. The **"Are you sure?"** page shows who gets the money, their account number, when they joined, and your balance
   after. If you have never paid this account before, it says so.
7. Tap **Yes, send**. In the app you confirm with your fingerprint or screen lock.

Good to know:

- Money arrives **instantly** and there is no fee.
- A transfer **cannot be reversed**. If you sent to the wrong person, ask them to send it back.
- If the name does not match you can still send, but you must tick a box to say you understand. Only do that when you
  are sure, for example when a friend's account is under their full legal name.
- A review is valid for 10 minutes. After that, start again.
- Tapping **Yes, send** twice, or retrying after your connection dropped, sends the money only once.
- **Cancel** on the review page sends nothing.
- You can check up to 30 names in 10 minutes. This stops people from guessing names to find out whose account is whose.
- "Send again" (home page, app) and "Recent recipients" fill in people you paid before.

## Pay at a shop

Shops that take DarkCoin show a **Pay with DarkCoin** button, or send you a payment link.

1. You land on DarkCoin's pay page, showing the shop, the amount and what it is for. Sign in if asked.
2. Check them, and tap **Pay**. (If your balance is too low, it tells you how much is missing and offers **Top up**.)
3. You go back to the shop, which is told about the payment straight away.

**In the app:** when a shop gives you a link (in a chat, an email, or the browser), tap **Share** and choose
**DarkCoin**, or copy the link and use **Pay link** on the home screen. Confirm with your fingerprint, then tap
**Back to** *the shop's name*.

A shop can never take money from your account by itself: every payment needs you to confirm it. If a shop refunds you,
the money comes back as a **Refund** line in your statement.

"Log in with DarkCoin" on a shop's site only shares what the page lists (your name, email, or balance) after you tap
**Allow**. It never lets the shop move money.

## Statement and receipts

**Statement** shows every movement on your account:

- Choose a period (this month, last month, last 3 months, this year, all time, or your own dates on the website).
- Filter by money in / money out (and by type on the website), or search by name, reference, account number or ID.
- At the top: opening balance, money in, money out and closing balance.
- Each line shows the balance after it.
- **Download CSV** (website) or the export button (app) gives a spreadsheet file. On the website you can also print
  the statement or save it as a PDF.

Tap any line for its **receipt**: who, when, the reference, the transaction ID and your balance after. You can share
or print it, and for a transfer you sent, **Send again**.

## The Android app

**Install:** on your phone, open the repository's **darkcoin-latest** release page, download `DarkCoin.apk` and open
it. Android may ask you to allow installs from your browser or file manager the first time. To update, install the
newer `DarkCoin.apk` the same way; you stay signed in.

**First start:** enter the **server address** you were given (for example `pay.example.com`; `https://` is added for
you), then sign in or open an account.

The tabs are **Home**, **Send**, **Statement** and **Settings**. In **Settings**:

- **Fingerprint or screen lock** (on by default, if your phone has a screen lock): asked when you open the app, after
  a minute away, and before any money leaves your account.
- **Hide in recent apps** (on by default): the app shows blank in the app switcher and screenshots are blocked.
- **Appearance:** Light, Dark or Phone setting.
- **Sign out.** Your sign-in on a phone lasts 30 days from the last time you used the app.

Your sign-in is stored encrypted on the phone, with a key that cannot be copied off it. Backups of the app are turned
off, so a lost phone's backup does not contain it.

## Light and dark theme

- **Website:** the **Light / Dark / Auto** buttons are at the bottom of the left menu. On a phone browser, use the
  button at the top right (it switches Light → Dark → Auto). **Auto** follows your device. The choice is remembered in
  that browser.
- **App:** Settings → Appearance.

## Password and signed-in devices

**Website:** **Security** in the menu. **App:** Settings → *Change password* or *Signed-in devices*.

- **Signed in** lists every browser and phone signed in to your account, e.g. "Firefox on Windows" or "Google Pixel 8",
  with when it was last active. *This browser* / *This phone* marks the one you are using.
- **Sign out** next to a device signs just that one out. It needs your password to sign in again.
- **Sign out everywhere else** signs out all of them except the one you are using.
- **Change password** asks for your current password, then the new one twice (at least 10 characters). It also
  **signs out every other browser and phone**; the one you are using stays signed in.
- Shops where you used "Log in with DarkCoin" lose their sign-in too, when you change your password or sign out
  everywhere else.

**Lost your phone?** On a computer, open the website, go to **Security**, and sign the phone out (or change your
password). The app on that phone stops working at once. Your money can't be sent from it anyway without your
fingerprint or screen lock.

## Staying safe

- DarkCoin will **never** ask you to move money to a "safe account", or for your password, by phone, email or chat.
- If someone asks you to pay by message, check with them in another way before sending, especially when the app says
  it is a **new recipient** or the **name does not match**.
- Use a password you don't use anywhere else.
- Keep the app lock on: then nobody can open the app or send money without your fingerprint or screen lock, even on
  an unlocked phone.
- Look at your signed-in devices now and then. If you see one you don't know, sign it out and change your password.

## Questions

**Is 1 DC really always 1 €?** Yes. Top-ups give 1 DC per euro, and prices are in DC at the same value.

**How long does a transfer take?** It is instant, at any hour.

**Are there fees?** DarkCoin charges none for top-ups, transfers or payments.

**I sent money to the wrong account.** Transfers can't be reversed. Ask the person to send it back. This is why
the name check and the "Are you sure?" page exist.

**Why does my friend's name not match?** Their account may be under a longer or different name. Ask them for the exact
name, or what their app shows in Settings.

**"Too many name checks"?** Wait up to 10 minutes and try again.

**The app says I'm signed out.** Your sign-in expired (30 days without opening the app), or the phone was signed out
from Security, or the password was changed on another device. Sign in again.

**Can I use DarkCoin on an iPhone?** Use the website in Safari. It works on phones and has the same features.
