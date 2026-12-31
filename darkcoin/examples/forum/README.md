# DarkForum: a members' forum paid with DarkCoin

A complete forum site that uses DarkCoin for sign-in and for money. People sign in with their DarkCoin account
("Log in with DarkCoin", no new password), pick a username and pay **1 DC once** to join. Members read, open topics,
reply, like, search, and post photos, animated GIFs and videos; each has a profile picture and a small photo album.
**VIPs** pay for 30 days at a time (5 DC by default) and get private messages and VIP-only forums.
**Admins** create and order forums, moderate topics, handle reports and run the members.

| Role | Can |
| --- | --- |
| Guest | See the forum list and topic titles (the posts themselves are for members) |
| Signed in, not paid | The same, plus the join page. Nothing is posted until the 1 DC is paid |
| Member | Read everything (except VIP forums), open topics, reply, quote, like posts, search. Post up to 6 photos, animated GIFs or videos (2 of them videos) per post; edit and delete their own posts. Profile picture, bio and an album of up to 30 photos. Report a post or message to the admins. Can **answer** a private message from a VIP or an admin, and block anyone from writing to them |
| VIP | Everything a member can, plus: start private messages with any member (with photos, GIFs and videos), VIP-only forums, a VIP badge. A reminder appears 3 days before VIP ends |
| Admin | Everything, plus the Admin page: create, rename, reorder, delete forums (and make them VIP-only); pin, lock, move, delete topics; edit or delete any post; handle reports (dismiss, or delete the post or message); make or remove admins; suspend members; give or end VIP days; set the VIP price and length; see every payment |

## Run it

On a real server with HTTPS, follow [../../docs/DEPLOY_EVERYTHING.md](../../docs/DEPLOY_EVERYTHING.md). To try it locally:

1. Start a DarkCoin server (see `darkcoin/README.md`; `DC_DEV=1` gives test coins without Stripe).
2. Sign in to DarkCoin with the account that should **receive** the money (a separate account: an account can't pay
   its own site, so join the forum with your personal account). Under *Developers*, register a site:
   - redirect URL: `http://localhost:8010/callback`
   - webhook URL: `http://localhost:8010/webhook`
   Keep the three keys it shows: `dc_sk_…`, `dc_app_…`, `whsec_…`.
3. Start the forum:

```bash
sudo apt install ffmpeg          # for videos (without it the forum works, but video uploads are switched off)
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

## Photos, GIFs and videos

Up to 6 per post or message, of which up to 2 videos. Nothing a member uploads is stored as it came: every file is
opened, checked and written again, so camera data such as the GPS position is dropped and a file that only pretends
to be a picture or a video is refused.

| Kind | Accepted | Stored as |
| --- | --- | --- |
| Photo | JPEG, PNG, WebP, GIF, up to 8 MB (iPhone HEIC too if `pillow-heif` is installed) | JPEG, at most 2000 px, turned the right way up, plus a 480 px thumbnail |
| Animated GIF | animated GIF, WebP or PNG, up to 20 MB and 400 frames | a new animated GIF of at most 640 px (it keeps moving), plus a still thumbnail |
| Video | MP4, MOV (phones) or WebM, up to 150 MB and 5 minutes | MP4 (H.264 and AAC, which every browser plays) without metadata, plus a poster picture. An H.264 phone video is only re-packed, which takes a second; anything else is converted to 720p |
| Profile picture | any photo | a 256 x 256 square from the middle |

Videos play in the page (with seeking); photos and GIFs open large when clicked. Files are served through the forum,
which checks that the viewer may see them: members only (VIPs for VIP forums), and a private message's files only to
its two people (and to admins once it has been reported to them). Profile pictures are shown to everyone.

ffmpeg only ever opens the two container types above, and is told which one, so a crafted file can't make it read
playlists or other files. A request larger than about 380 MB is refused (413) before it fills the disk. Behind nginx,
set `client_max_body_size 400m;` and a longer `proxy_read_timeout` (converting a video can take a minute).

## Safety built in

Sign-in state and CSRF checks on every form, a strict Content-Security-Policy (no inline scripts), no framing, rate
limits on posting, replies, messages, uploads (60 photos and 10 videos an hour) and reports, a size limit on requests,
escaped text (links made clickable with `nofollow`), suspended members are signed out and can only read, and the last
admin can't remove themselves. Members can report posts and private messages, and block people from messaging them.
Search covers topic titles and posts, and never shows VIP forums to non-VIPs.

## Tests

```bash
cd darkcoin/examples/forum && python3 -m pytest -q tests     # 29 tests with a pretend DarkCoin (video tests need ffmpeg)
cd darkcoin && python3 -m pytest -q tests/test_forum_e2e.py  # the real DarkCoin server and the forum together
```
