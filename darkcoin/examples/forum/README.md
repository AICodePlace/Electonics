# DarkForum: a members' forum paid with DarkCoin

A complete forum site that uses DarkCoin for sign-in and for money. People sign in with their DarkCoin account
("Log in with DarkCoin", no new password), pick a username and pay **1 DC once** to join. Members read, open topics,
reply and post photos. **VIPs** pay for 30 days at a time (5 DC by default) and get private messages and VIP-only forums.
**Admins** create and order forums, moderate topics and run the members.

| Role | Can |
| --- | --- |
| Guest | See the forum list and topic titles (the posts themselves are for members) |
| Signed in, not paid | The same, plus the join page. Nothing is posted until the 1 DC is paid |
| Member | Read everything (except VIP forums), open topics, reply, quote, post up to 6 photos per post, edit and delete their own posts, profile and bio. Can **answer** a private message from a VIP or an admin |
| VIP | Everything a member can, plus: start private messages with any member (with photos), VIP-only forums, a VIP badge |
| Admin | Everything, plus the Admin page: create, rename, reorder, delete forums (and make them VIP-only); pin, lock, move, delete topics; edit or delete any post; make or remove admins; suspend members; give or end VIP days; set the VIP price and length; see every payment |

## Run it

1. Start a DarkCoin server (see `darkcoin/README.md`; `DC_DEV=1` gives test coins without Stripe).
2. Sign in to DarkCoin with the account that should **receive** the money. Under *Developers*, register a site:
   - redirect URL: `http://localhost:8010/callback`
   - webhook URL: `http://localhost:8010/webhook`
   Keep the three keys it shows: `dc_sk_…`, `dc_app_…`, `whsec_…`.
3. Start the forum:

```bash
cd darkcoin/examples/forum
pip install -r requirements.txt
export DARKCOIN_URL=http://127.0.0.1:8000
export DARKCOIN_SECRET_KEY=dc_sk_...  DARKCOIN_CLIENT_ID=dc_app_...  DARKCOIN_WEBHOOK_SECRET=whsec_...
export FORUM_URL=http://localhost:8010
uvicorn --factory darkforum.app:create_app --port 8010
```

4. Open http://localhost:8010 and join. **The first person to pay becomes the admin.** To choose admins yourself
   instead, set `FORUM_ADMINS` to their DarkCoin user ids (`usr_…`, comma separated). Then create forums on the Admin page.

| Setting | Default | Meaning |
| --- | --- | --- |
| `FORUM_URL` | `http://localhost:8010` | The forum's public address (used for sign-in and payment return links) |
| `FORUM_DB` | `forum.db` | SQLite database |
| `FORUM_UPLOADS` | `uploads` | Folder for photos (keep it out of any public web folder: photos are served only to people allowed to see them) |
| `FORUM_NAME` | `DarkForum` | Name shown in the header and on DarkCoin's pay page |
| `FORUM_JOIN_FEE` | `100` | Joining fee in cents (100 = 1 DC) |
| `FORUM_ADMINS` | empty | DarkCoin user ids that are admins; empty: the first paying member |
| `DARKCOIN_*` | | The DarkCoin address and the site's keys. Keep the keys in the environment, never in the code |

The VIP price and length are set on the Admin page (0.50 to 1,000 DC, 1 to 365 days).

## How payments work

- Joining and VIP each create a DarkCoin payment (`order_ref` `fp_…`, the member's DarkCoin id as `customer`) and send
  the member to DarkCoin's own pay page. The member confirms there; the forum never moves money by itself.
- When the member comes back (`/paid`) the forum asks DarkCoin for the payment, and the `payment.succeeded` webhook
  does the same in the background. Either way the payment counts only if its status is succeeded, its amount and
  reference match, and **it was paid by that member's own DarkCoin account**. It is applied once, even if both arrive.
- VIP purchases add up: buying again before the end adds the days to the end date.

## Photos

Up to 6 per post or message, 8 MB each (JPEG, PNG, WebP or GIF; iPhone HEIC photos too if `pillow-heif` is installed). Every photo is opened and re-saved as a new JPEG
(at most 2000 px, with a 480 px thumbnail): this turns it the right way up, drops camera data such as GPS position,
and refuses files that are not really pictures. Photos are served through the forum, which checks that the viewer may
see the post (members; VIPs for VIP forums; only the two people in a private message).

## Safety built in

Sign-in state and CSRF checks on every form, a strict Content-Security-Policy (no inline scripts), no framing, rate
limits on posting, replies, messages and uploads, escaped text (links made clickable with `nofollow`), suspended members
are signed out and can only read, and the last admin can't remove themselves.

## Tests

```bash
cd darkcoin/examples/forum && python3 -m pytest -q tests     # 16 tests with a pretend DarkCoin
cd darkcoin && python3 -m pytest -q tests/test_forum_e2e.py  # the real DarkCoin server and the forum together
```
