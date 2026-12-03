# Parchi POS

A light point-of-sale for an Android phone. Tap what the customer ordered,
press **Print**, and two slips come out of the network thermal printer:

1. **The bill**, with prices, for the customer.
2. **The parchi**, with items and quantities in big type and no prices, for
   the kitchen.

Both carry the same **token number**. The kitchen calls it out, and the
customer holding that bill collects the order. Tokens start again at 1 every
morning.

```
phone (this app)  ──TCP──────▶  Wi-Fi/LAN printer (192.168.x.x:9100)
                  ──Bluetooth─▶  Bluetooth printer (paired in Android settings)
```

The bill and the parchi can go to one printer, or to two: a bill printer at
the counter and a kitchen printer. Either can be Wi-Fi/LAN or Bluetooth.

No server, account or internet is needed to bill. Sales are stored on the
phone and can be exported as CSV.

Started as a copy of [escpos-print-bridge](https://github.com/beingretrogamer/escpos-print-bridge).
The printer queue and connection handling came across from it. The HTTP
bridge did not: this app prints by itself, so it needs no foreground service
and has nothing listening on a port.

## Set up

1. **Settings → Printers → Bill printer**:
   - **Wi-Fi / LAN**: enter the printer IP and port (usually `9100`). The phone
     must be on the same Wi-Fi as the printer.
   - **Bluetooth**: first pair the printer in Android's own Bluetooth settings
     (the PIN is usually `0000` or `1234`). Then tap **Choose Bluetooth
     printer** and pick it from the paired devices; likely printers are listed
     first. On Android 12 and later the app asks once for the **Nearby
     devices** permission. It never scans and never needs location.

   Choose 80 or 58 mm paper (most Bluetooth printers are 58 mm), then press
   **Test bill printer**.
2. **Kitchen printer (for the parchi)**: leave it on **Same as the bill
   printer** for one printer. Otherwise pick its own Wi-Fi/LAN or Bluetooth
   printer and its paper, then press **Test kitchen printer**. With two
   printers, each sale prints the bill at the counter and the parchi in the
   kitchen at the same time. If one of them fails, **Retry** reprints only that
   slip.
3. In the same screen, fill in the address, phone, optional GSTIN and
   footer. These are printed at the top and bottom of the bill. The bill
   starts with a drawn Scoops & Sips logo (previewed in Settings). Turn it
   off to print the shop name as text instead. **Small print**, on by
   default, uses the printer's smaller font for shorter slips.
4. **Menu**: the app starts with the TUB's × Scoops & Sips menu already
   loaded: 73 items in 16 categories, copied from the boards. Items with
   sizes or flavours are one tile each. Adding or editing an item:
   - **Name**, then **Category**: type one, or tap one the menu already has.
   - **Price** on the number keypad. For sizes or flavours, tap
     **+ Sizes or flavours** and fill a row per size (name and price);
     **+ Add a size** adds another, ✕ removes one.
   - **On the platforms** (when the outlet takes Swiggy / Zomato orders): a
     number box per size and platform, each showing in grey the menu price
     it falls back to when left blank.

   **Paste a list** takes one item per line, sizes as `Half 40 / Full 80`,
   for example `Veg Momos, Half 40 / Full 80, Momos`. Use ↑ ↓ to put
   the bestsellers first. **Reset to the board menu** brings the original
   menu back.

## At the counter

- **The header:** the shop's name, with the sync status under it once the
  device is on Parchi Cloud. On a phone, Tables, Sales, Dues, Menu and Settings
  are icons; press and hold one for its name. On a tablet or an open Fold they
  show their names too.
- **Tablet or open Fold:** the order sits beside the menu and stays there,
  instead of covering the menu's lower half.
- **Text sizes** on every screen step with the screen: a size smaller on
  phones under 360dp wide, a size larger on a tablet or open Fold, and they
  follow the phone's font-size setting. Buttons and headers that run out of
  room take a second line or a shorter label rather than cutting off.
- **All** shows each category under its name, and the name of the category
  you're in stays at the top as you scroll.
- Tap a tile to add it, and tap again for more. For momos, waffles, scoops,
  mojitos and similar items, the app shows each size or flavour as a big
  button with its price.
- **Edit while billing:** tap a line in the cart to change its name, rate or
  quantity, or to add a note for the kitchen, such as "less spicy" or "Mint
  mojito" for a combo. Notes print on both slips. The edit applies to that
  bill only and never changes the menu.
- **Search** filters the whole menu as you type.
- **+ Custom**, next to the search box, rings up something that isn't on the
  menu. If nothing matches a search, the last tile offers to add what you
  typed, so only the price is left to fill in. Tick **Save to menu for next
  time** (and optionally pick a category) to keep it on the menu as a tile. If
  the menu already has a single-price item of that name, its price is updated
  instead of adding a duplicate.
- **Discount** in the order header takes a percent or a rupee amount off the
  whole bill, with an optional reason. The bill prints the subtotal, the
  discount and the total.
- Optionally enter a customer name, pick **Cash**, **UPI** or **Credit**, then
  press **Print**, which prints the bill and the parchi.
- **Credit (udhaar)** puts the bill on the customer's account and needs their
  name. The name box suggests customers who already have an account.
- **Split** is for a bill paid partly in cash and partly by UPI. On **Print**
  or **Save**, type the cash received; the rest is UPI. The bill prints
  *Paid: Cash Rs.100 + UPI Rs.79*. Each part counts with its own payment
  everywhere: the Cash and UPI tiles, cash in hand, the shared summary, and
  the CSV (`paid_cash`, `paid_upi`). A table bill can be settled the same way
  (**Split: part Cash, part UPI**).
- **Save** next to it records the sale without printing either slip. It gets a
  token like any other sale, and you can print it later from **Sales**.
- **Missed a bill on an earlier day?** In **Sales**, go back to that day and
  tap **+ Add a missed bill for this day**, or tap **📅 Today** on the order and
  pick the date. That one order goes on that day, with the next token there.
  Every new order starts on today again.
- **Bill on the wrong day?** In **Sales**, tap it and pick **Change date**. It
  moves to that day with the next token there.
- **Wrong payment mode?** Tap the bill in **Sales** and pick **Change
  payment**, then Cash, UPI, Split or Credit. Split asks for the new cash
  part, so a split bill's amounts can be corrected too. The day's figures
  and the customer's balance follow.
- The sale is saved **before** anything prints, and the cart clears straight
  away for the next customer. If a printer is off or out of range, the app
  says which slip didn't print and offers **Retry** for just that slip. The
  sale is never lost, and you can reprint it later from **Sales**.

## Sales

- Shows the day's total, the cash/UPI split, item-wise quantities, and every
  bill. Use ‹ › to move between days.
- The summary also shows sales on credit, discounts given, and dues
  collected that day, split by Cash and UPI, as label and amount rows in
  groups: cash in hand and spending first, then order types, platforms and
  devices. On a tablet the groups sit side by side.
- Each bill is one two-line row: its token; what was on it, then the time,
  order type, device and any discount; the amount over how it was paid.
  Long lines end in "…" rather than wrapping, so every row is the same height
  and the amounts form one column.
- Tap a bill to reprint the bill, the parchi or both, or to **void** it.
  Voiding asks for a reason and will not go ahead without one. A voided bill
  stays listed, struck through, with its reason, and is left out of the
  totals.

## Swiggy and Zomato orders

For an outlet that takes orders on the platforms, so the stock and the
kitchen count them too.

- **Turning it on:** on Parchi Cloud, the owner picks the platforms in the
  portal (Bill header → Takes orders on). A device of its own: Settings →
  *Take Swiggy orders* / *Take Zomato orders*.
- **On the till:** a row above the categories: **Counter · Swiggy · Zomato**.
  Pick the platform before or after adding items.
  - Prices: each item and size can have its own platform price. Items
    without one use the menu price. Lines already in the order take the new
    prices when you switch. Set them in any of these places:
    - **Menu → Swiggy / Zomato prices:** every item in one list, by
      category, a row per item or size with the menu price beside a number
      box; one list per platform, or per restaurant when the outlet is
      listed as several (a restaurant's blank price falls back to its
      platform's). Tick *Same prices on …* to fill another list at once.
      **Paste list** fills the boxes from lines of `Item name = price`, or
      `Item name = Half 160 / Full 290` (names matched ignoring case,
      spaces and `&`/`and`); check them, then Save.
    - **One item:** tap it in the Menu and fill its **On the platforms**
      grid.
    - **On Parchi Cloud:** the portal's Menu.
    - Blank always means the menu price.
    - **The platform's own sizes:** when a platform sells it in sizes the
      counter doesn't use (momos as `4 pcs 99 / 8 pcs 179` on Zomato, Half /
      Full at the counter), tap *Zomato sells it in sizes of its own…* in
      the item and type them with their prices. On that platform the item
      offers those sizes instead.
  - **Packing charge:** worked out from the packing rules as items are
    added, and shown under the order. Example rules: Waffles ₹10 once per
    order, Snacks ₹6 for each item; an order with 1 waffle and 2 snacks gets
    ₹22. The cashier taps it to change it for that order, or to go back to
    the rules. It is kept on the bill for the payout, outside the food total.
  - **Discount:** enter the platform's promo on the order with **Discount**,
    as for a counter bill.
  - The box under the order takes the platform's order number (optional).
  - **Send to kitchen** saves the order and prints the kitchen parchi only,
    with SWIGGY or ZOMATO and the order number on top. The platform gives
    the customer its own invoice, so the order takes no shop invoice number.
  - The till goes back to Counter for the next customer.
- **The day's figures:** platform orders count in sales and items sold, show
  as an *Online* tile and line in Sales and the share summary, and stay out
  of the cash in hand.

### Payouts and reconciliation

**Settings → Swiggy & Zomato payouts** (a manager's PIN on Parchi Cloud).

- **Terms**, one set per platform, copied from its payout statement:
  - commission %, and whether it is also charged on packing
  - other fee % (Zomato's *payment mechanism fee*) and any fixed fee per order
  - GST on commission and fees (18%)
  - TDS %
  - food GST %: enter 5 when platform prices include the 5% food GST the
    platform pays under section 9(5). This is the case when the customer
    sees *Taxes ₹0*; the platform takes back 5/105 of the order value.
  - the share of discounts the restaurant pays
  - the day the payout week starts, and how many days later the money
    arrives
- **Several restaurants on one platform** (one kitchen listed on Swiggy as
  Scoops and Sips for waffles and shakes, and Chaska Club for snacks):
  - Add each under **Restaurants…** on that platform's card, the main one
    first.
  - Each gets its own terms (copied from its own statement), its own
    payout weeks and its own recorded payouts.
  - The till shows one chip per restaurant (*Chaska Club / Swiggy*), the
    bill keeps which one took the order, and the kitchen parchi prints its
    name under SWIGGY so the right brand's box is used.
  - Orders rung up before the restaurants were added count towards the
    first one.
  - Platform prices and packing rules stay shared: the two restaurants sell
    different items.
- **Packing charges**, the same on both platforms: one rule per category,
  either once per order that has any of it or for each item. A blank
  category means every item.
- **The arithmetic**, worked out on each week's totals as the statement
  does:
  - order value = food at platform prices + packing − discounts
  - payout = order value − commission − fees − GST on them − TDS − food GST
- **Payout weeks**, newest first, each with:
  - the orders it holds
  - the expected payout
  - the due date
  - *Due*, *Not due*, or what was received and the difference
- **Tap a week** for:
  - its breakdown
  - the order list, with each order's expected payout, to tick off against
    the platform's
  - **Share as CSV**
  - **Record payout received**: amount, date, UTR, and the platform's own
    adjustments (penalties, refunds, a deduction carried from another week;
    minus for deductions). The difference is received − (expected +
    adjustments).
- **For example**, Zomato's week of 23–29 Nov 2026:
  - Terms: 25% commission, 1.84% payment fee, 18% GST, 5% food GST.
  - Net order value: ₹3,837.02.
  - Expected: ₹959.26 + ₹70.60 in fees, ₹368.09 in tax, payout ₹2,439.07,
    exactly as the statement shows.
- Terms and recorded payouts are kept on this device, not synced yet.

## Expenses

What the shop pays out for the day's running: milk, gas, ice, a repair.

- **Sales → + Add expense:** the amount, where the money came from, what it
  was for (tap a suggestion or type one), and an optional note. It goes on
  the day Sales is showing; a past day needs the *back-dated bills* rule's
  PIN, as a missed bill does.
  - **Cash:** from the drawer. It comes out of the cash in hand.
  - **UPI:** from the shop's UPI or bank.
  - **Owner:** paid out of the owner's pocket, not from the till.
- **The day's figures:**
  - *Cash in hand* = cash bills + cash dues collected − cash expenses.
  - *Sales after expenses* = the day's sales − every expense.
  - **Share summary** sends both.
- **A mistake:** tap the expense and **Void expense**, with a reason. Expenses
  are never edited: a wrong one is voided and recorded again. The till
  rules *Record an expense* (anyone, by default) and *Void an expense*
  (manager's PIN, by default) decide who may.
- **On Parchi Cloud:** every device of the outlet and the portal's Expenses
  page see them. A device that isn't connected keeps its own and uploads
  them when it connects; disconnecting keeps this device's own.

## Dine-in, takeaway and delivery

Every bill says how the food left the kitchen, so the BOM in IceCreamOS /
Parchi Cloud can add packing (boxes, bags, cutlery) to takeaway and delivery
orders and leave it off dine-in, and profit can be read by order type.

- **Counter bills:** pick **Dine-in** or **Takeaway** above the payment
  buttons. Each new order starts as the outlet's usual one, set in
  **Settings → Counter bills start as**.
- **Table bills** are always dine-in; **Swiggy and Zomato** orders always
  delivery.
- The **kitchen parchi** prints **TAKEAWAY - PACK** or **DINE IN** under the
  token, and the bill prints Dine In or Takeaway.
- **Sales** shows the day split by type, for example *Dine-in ₹2,450 (12) ·
  Takeaway ₹1,180 (9) · Delivery ₹860 (4)*. The shared summary and the CSV
  (`order_type`) carry it too.
- **Wrong type?** Tap the counter bill in Sales and pick **Change dine-in /
  takeaway**.
- Bills from before this have no type, except table bills (dine-in) and
  platform orders (delivery); they show as *Type not set*.
- Each bill is sent with `orderType` set to `DINE_IN`, `TAKEAWAY` or
  `DELIVERY`, to Parchi Cloud and to IceCreamOS.

## Wastage

Food or stock thrown away: spoiled, burnt, dropped or sent back.

- **Sales → + Record wastage:** what it was (pick a dish from the menu, or
  type a raw material such as *Milk*), how much (pcs or plate for a dish;
  kg, g, ltr, ml or pcs for a material), why (*Expired / spoiled*,
  *Burnt / cooking error*, *Dropped / damaged*, *Returned by customer*,
  *Other*), and an optional note. It goes on the day Sales is showing.
- **No rupees on the phone:** the BOM costs each entry from its recipe, takes
  it out of stock and shows it as a loss against profit.
- **A mistake:** tap the entry and **Void entry**, with a reason. Like
  expenses, entries are never edited, and the same till rules decide who may
  record (*Record an expense*) and void (*Void an expense*).
- The **shared summary** lists the day's wastage.
- **Export wastage (CSV)** saves the whole register as `wastage-<date>.csv`, one
  row per entry, with these columns:
  - date, time, name, material (yes/no), qty, unit, reason, note
  - status (OK / VOID), void reason
  - item id, variant, phone, id

  It has no `bill_id` column, so a dashboard can tell it from a sales export,
  and the `id` lets it drop repeats when several exports are loaded.
- Each entry syncs as a `wastage` record (item, itemId, variant, material,
  qty, unit, reason, note), voided like an expense. A device that isn't
  connected keeps its own and uploads them when it connects.

## Dues (credit accounts)

- **Dues** at the top of the till lists every credit customer and what they
  owe, largest first, with the total outstanding.
- Tap a customer for their statement: each credit bill (+) and payment (−),
  with the balance after each.
- **Receive payment** records money against the balance. The amount starts at
  the full balance, so settling up is one tap. Pick Cash or UPI and add a note
  if needed. A **discount allowed** (for example, rounding 1,005 down to
  1,000) also reduces the balance. Afterwards you can print a receipt slip
  that shows the balance left.
- Tap a payment to reprint its receipt, or to void it. Voiding needs a reason
  and puts the amount back on the balance.
- **Share statement** sends the account as plain text to WhatsApp.
- Balances are always worked out from the bills and payments, so voiding a
  credit bill or changing its payment mode corrects the balance by itself.
  Payments received are kept on this phone only and are not sent by cloud
  sync.
- **Share summary** sends a plain-text summary to WhatsApp or similar.
- **Export day** and **Export all sales** save a CSV through the system's
  Save dialog, so you can put it in Downloads or Drive. The CSV has one row
  per item line, with these columns:
  - date, time, token, bill id, customer, payment, status, void reason
  - item, qty, rate, amount
  - bill discount, discount reason, bill total
  - `order_type`
  - for Swiggy / Zomato orders:
    - `channel` (Swiggy, Zomato)
    - `channel_order_id` (the platform's order number)
    - `listing_name` (which of the outlet's restaurants on it)
    - `packing` (the packing charge the platform pays on)

  These last four are blank on counter bills.

## Parchi Cloud

Every device of a shop shares one set of bills, payments, customers and one
menu through Parchi Cloud. The till never waits for the internet: a bill is
saved and printed first, and goes up when the device is online.

**Connecting a device:**

1. The owner makes a code in the portal: **Devices → Add a device**.
2. On the device, open **Settings → Parchi Cloud**, type the code and a name
   for the device ("Counter"), and press **Connect**.

What happens on connect:

- **Uploads.** Only what was rung up on this device goes up: its own bills
  and its dues payments, stamped with its new device id.
  - Bills it saw from other devices (through IceCreamOS) stay where they are;
    each device uploads its own.
  - Anything it got from an earlier account never goes. That includes the
    bills of a device whose slot it took over with **Replace**: they show as
    this device's while it is in that account, but they came from the account.
  - The server refuses a new bill or payment stamped with another device's id.
- **Its letter.** It keeps its old letter if it's free.
- **Menu.**
  - If the account already has a menu, it replaces the device's. The old one
    is kept in a backup file (`menu.backup-<time>.json`, one per connect).
  - If the account has none yet, the Parchi Cloud screen offers to upload
    the device's menu. That needs an owner's or manager's PIN.
- **Bill header.** It works the same way as the menu.
- **Customers.** Every credit name becomes a customer. The id comes from the
  name, so two devices that know "Ramesh" make the same customer.

From then on:

- **Sync is instant.** While Parchi is open, the device keeps a live
  connection to the account (from 0.9.0).
  - **What travels at once:** a bill, a void, a payment, a table round, a menu
    change, from any device or the portal, shows everywhere in under a second.
  - **Screens left open update themselves:** the till, Tables, an order, Sales,
    Dues and the Menu redraw as something arrives (Sales, Dues and Menu from
    0.12.1). A sync that brings nothing new leaves the screen alone.
  - **Without the connection** (a poor network, or a minute after Parchi
    closes), it syncs every 10 seconds and right after every change, as before.
  - **Bills still waiting when the app closes** go as soon as there is network.
- **Refused by the account.** A bill the account refused is listed under
  *Not accepted by Parchi Cloud* on the Parchi Cloud screen.
  - **When it goes again:** once each time the app starts, and when you press
    **Send again**. The account's rules may have changed in between.
- **Sync status.** Under the shop's name: "● Live · Galla" in green when
  everything is up, "● 3 waiting" or "● Offline" in amber when bills are
  waiting, red when sync has stopped. Tap it for details. The Parchi Cloud
  screen lists each device of the outlet with its app version and when it
  last synced, and says when a newer version is out.
- **Other devices' bills** appear in Sales, with the device's name.
  - **IceCreamOS copies:** copies of other phones' bills from the old
    IceCreamOS feed show only once that phone has uploaded them to the account.
    That way every device shows the same sales. The copies stay on the device,
    and show again if it leaves the account.
- **Dues** count each credit bill and payment on its customer.
  - **Merges:** if the owner merges two customers in the portal (the same
    person typed twice), every device's Dues shows them as one, under the real
    customer's name.
  - **Payments:** a payment on that account goes on the real customer.
- **Edits on two devices both survive.** A void on one device and a payment
  change on another are separate edits. If two devices edit the same thing,
  the later edit wins.
- **Invoice numbers.** New bills get one, like `A/26-27/000123`, printed
  under the token. Each device has its own series per financial year, so
  devices never clash, even offline.
- **Menu and bill header** come from the account. They are edited in the
  portal, or on the device after an owner or manager unlocks it (below).
- **Clock.** Times follow Parchi Cloud's clock, so a device with a wrong
  clock still files bills on the right day.
- **History.** A new device downloads the last 90 days plus every credit bill
  and payment. Opening an older day in Sales fetches it.

**Owners and managers on the device.** Each sets a PIN in the portal under
**My account**. It is checked on the device, offline.

- **Unlock.** Tap the padlock in the till's header and type the PIN. The
  header then shows who is unlocked and the time left. While unlocked, the
  Menu screen and the bill header in Settings can be edited, and a custom
  item can be saved to the menu. It locks again after 5 minutes without a
  tap, when Parchi is left, or with **Lock now**.
- **Till rules.** The owner decides in the portal what needs a PIN at the
  counter: custom items, price changes, discounts over a limit, bills on
  another day, voids, payment changes, voiding a dues payment, marking items
  sold out, seeing the day's totals, and for tables, taking back an item
  sent to the kitchen and reopening a printed bill. When one needs a PIN, the device asks
  at that moment. The approval is kept on the bill and shown in the portal.
- **Wrong PINs.** After 5 wrong PINs in a row, the pad locks for a minute.
- **Sold out.** Long-press an item on the till, or use **Sold out** on the
  Menu screen. It greys out on every device of the outlet until it's back.
- **Edits made offline** go up when the device is back online. If the
  person's PIN changed meanwhile, the account refuses the edit, and the device
  goes back to the account's version. The Parchi Cloud screen says what
  happened.

**App lock** (optional; the owner switches it on in the portal under Till
rules). The device asks for a PIN when Parchi is opened, and after it sits
unused for the set minutes.

- **Who can open it.** The outlet's staff PIN opens it, and so does any
  owner's or manager's own PIN.
- **Forgotten PIN.** The owner can change the staff PIN, or switch the lock
  off, in the portal. The device picks that up at its next sync.
- **Lost device.** Remove it in the portal; its data stays behind the lock.
- Devices that aren't connected never lock.

**Disconnect this device**, at the bottom of the Parchi Cloud screen, turns it
back into a till of its own. It needs the owner's PIN, and the confirmation
says what stays and what goes:

- **Stays:** the bills and payments rung up on this device, any IceCreamOS feed
  bills it held before connecting, and the menu as it is now.
- **Comes off:** what came down from the account. That means other devices'
  bills and payments, customers, staff, till rules, the outlet's settings and
  sold-out marks. It is all still in the account.

Remove the device in the portal as well, to free its place on the licence.

**Restore a saved menu** (Menu screen, on a device that isn't connected) brings
back the menu it had before Parchi Cloud, or the one saved when it joined an
account, or the board menu.

## Tables (dine-in)

**Who sees it:** a connected device whose outlet has tables, set up in the portal under Tables. It gets a **Tables** button on the till. Every other device is unchanged.

**Seating and ordering**
- **Tables** shows every table by area, live, with its seats:
  - free (plain);
  - running (blue): what has gone to the kitchen, and for how long;
  - a bill waiting for its payment (amber).
- **Seating:** tap a free table, optionally count the guests, and the till opens for that table.
- **Sending a round:** add dishes, then **Send to kitchen**. The kitchen printer prints the round with the table's name, and the device goes back to the tables.
  - Any device can add a round to any table.
  - A round never changes once sent.
- **Taking an item back:** open **Rounds sent** on the order screen and tap the item. The kitchen gets a CANCEL slip with the reason. The till rule *Take back an item sent to the kitchen* decides whether that needs a manager PIN.

**The order screen** (tap a busy table) shows what the bill comes to so far first, then the rounds as the kitchen got them, folded under **Rounds sent**. From there:
- **Print bill:**
  1. The device syncs first, so other devices' rounds are on it.
  2. A preview shows the discount and the outlet's service charge. The guest may refuse the charge; tap *Take service charge off*.
  3. The bill prints with its invoice number, marked "To pay".
- **Settle** when the guest pays: Cash, UPI, or onto a customer's dues. Until then Sales and the day close show the bill as *Not settled*.
- **Reopen** a printed bill (till rule *Reopen a printed table bill*): it is voided, keeping its number, and the next bill gets a new one.
- **More:**
  - move the order to a free table;
  - combine it with another table (one bill for both);
  - change the number of guests;
  - reprint a kitchen slip;
  - cancel the order.

**Two devices on one table:**
- **Rounds from both at once:** both stand.
- **A round that arrives after the bill was printed:** the order says so. *Bill the rest* prints a second bill for just those dishes.

**Before an outlet starts using tables,** every one of its devices must be on 0.8.0 or later. In the portal, under App versions, set the minimum to 0.8.0. An older version can't read a bill that hasn't been paid yet.

## Cloud sync (IceCreamOS)

*For devices not connected to Parchi Cloud. Connecting a device to Parchi
Cloud switches IceCreamOS sync off for it.*

Every bill can also go to IceCreamOS, where it becomes an ordinary retail sale:
stock is deducted, and the sale, payment and accounts are booked.

1. In IceCreamOS, open **Settings → Parchi POS → Add phone**. Give the phone a
   name and pick where its sales take stock from. Copy the key it shows.
2. On the phone, open **Settings → Cloud sync**, paste the key and press
   **Sync now**.

Each phone then sends **every bill it holds, old ones included**, and after
that each new bill and each edit: void, restore, change date, change payment.
The phone never waits for the internet. Bills rung up offline go out on the
next sync, which runs after each sale, whenever the till is opened, and every
five minutes while it is open. Bills not sent yet show **↑ not synced** in
**Sales**.

In IceCreamOS, a bill posts once each item name on it is linked to a
material. A bill posts even if IceCreamOS shows no stock for it: the sale
happened, so it is booked and that location's stock goes negative, which
shows what was never received. **Settings → Parchi POS** lists the unlinked
names, any bill that could not post (for example a made-to-order item with
no recipe), and a day-by-day check of what each phone rang up against what
reached the books.

A bill discount is booked as charged: the lines are reduced in proportion, so
IceCreamOS's total and GST match the bill. **Credit (udhaar) bills are not
booked in IceCreamOS yet**: they reach it and are held, and Dues on the phone
remains the record of what each customer owes. Payments taken in Dues are not
sent yet either.

Use one key per phone. To move a phone to a new key, press **New key** on that
phone's entry rather than adding the phone again, or its history arrives a
second time as another phone's.

### Several phones at once

Once synced, the phones work as one till:

- **Tokens carry the phone's letter.** IceCreamOS gives each phone a letter,
  so the counter phone prints A1, A2, … and the window phone B1, B2, …. Two
  phones billing at the same moment never hand out the same token. A phone
  prints plain numbers until its first sync.
- **Sales shows every phone.** Other phones' bills appear with the phone's
  name, and the day's totals cover all phones, with this phone's share
  underneath.
- **Any phone can edit any bill.** Void, restore, change date or change
  payment works on another phone's bill too. If two phones edit the same bill,
  the later edit wins.

Each phone still keeps its own menu and shop details for now; a menu managed
in IceCreamOS is next.

A phone sees the others' bills and edits when it syncs: after each sale,
when the till or Sales opens, and every five minutes.

## Limits, on purpose

- Prices are GST-inclusive. If a GSTIN is set, the bill says "Prices are
  inclusive of GST", but it does not split out the tax, because items carry
  no GST rate.
- Printers' built-in code pages have no ₹ and no Devanagari. ₹ prints as
  `Rs.`, and other non-ASCII text prints as `?`, so give items English names.
- Without cloud sync, data lives only on this phone, so export now and then.
  Uninstalling the app deletes the sales, including any not yet synced.

## Where the data lives

Everything is in one SQLite database on the phone, `parchi.db`: bills, dues
payments and the menu, with every amount in paise (₹45.50 is stored as 4550).
It is the same shape Parchi Cloud syncs, field for field.

Before 0.6.2 the app kept `sales.jsonl`, `receipts.jsonl` and `menu.json`.
The first start of 0.6.2 copies them into the database in one go and renames
them `*.imported`, so they stay on the phone as a backup.

## Install

**[Download the latest APK](../../releases/latest/download/parchi-pos.apk)**

Open that link on the phone and allow "install unknown apps" for your browser.

## Build

No dependencies. CI (`.github/workflows/build.yml`) builds the APK on every
push to `main`. A `v*` tag publishes a release:

```bash
git tag v0.1.0 && git push origin v0.1.0
```

Locally: JDK 17, the Android SDK, and Gradle 8.7, then `gradle testDebugUnitTest assembleDebug`.

The unit tests include the Parchi Cloud protocol fixtures in
`app/src/test/resources/protocol`, copied from `parchi-cloud/protocol/fixtures`:
the phone and the server must pass the same merge, totals and invoice cases.
The store tests run on real SQLite through Robolectric, a test-only dependency
that never reaches the APK.

The look is Parchi Cloud's: the same paper, ink and blue colours
(`res/values/colors.xml` mirrors `parchi-cloud/web/src/styles/tokens.css`; keep
them in step) and the same faces, bundled as font files in `res/font`:
Instrument Sans for text, Fraunces for titles and big totals, IBM Plex Mono for
labels. They are static, Latin-only cuts of the open-source fonts (SIL Open Font
Licence, copies in `assets/licenses`), about 150 KB in the APK. Android 7 has no
font resources and shows its system font instead.

`ScreenshotsTest` renders every screen to PNG at phone, opened-Fold and tablet
sizes, light and dark, for reviewing a UI change. It is skipped unless
`PARCHI_SHOTS` names an output folder; `PARCHI_SHOP` can name a records dump
(category, menuItem, outlet, customer, rules, table) to use a real menu:

```bash
PARCHI_SHOTS=/tmp/shots gradle testDebugUnitTest --tests '*ScreenshotsTest'
```

Two tests run the app's real sync code and screens against a real Parchi
Cloud server, and are skipped unless one is given (CI skips them):

```bash
# in parchi-cloud: npm run dev   (and an admin login on it)
PARCHI_E2E_URL=http://127.0.0.1:8787 PARCHI_E2E_ADMIN=admin PARCHI_E2E_PASSWORD=… \
  gradle testDebugUnitTest --tests '*E2ETest*'
```
