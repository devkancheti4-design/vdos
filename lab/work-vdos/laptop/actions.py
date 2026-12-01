# ---- hand-written actions (actions.py; scan.py merges this part into mac.py, so the Mac stays one codebase) -----------------------
# WhatsApp (messages, calls, files) through the vdos bridge inside WhatsApp Web, Google Meet, Spotify, contacts, the clipboard.
# No big APIs: AppleScript, the Mac's own tools, WhatsApp Web in your own Chrome (the bridge presses its buttons), and one free song
# search (Apple's + ListenBrainz) to name a Spotify track. VDOS_DRY=1 says what would happen and does nothing.
import base64 as _b64
import json as _json
import re as _re
import time as _time

STATE = os.environ.get("VDOS_STATE") or os.path.join(HOME, ".vdos")   # the brain says which state folder it uses
DESK = "http://127.0.0.1:8987"                       # serve.py: the map, and the desk where the bridge picks up its jobs
NAMESKIP = {"my", "to", "the", "on", "in", "via", "whatsapp", "please", "with", "send", "it", "link", "share", "and", "also", "a", "an",
            "google", "meet", "meeting", "new", "message", "create", "make", "start", "set", "up", "call", "video", "invite", "them",
            "her", "him", "file", "voice"}


def _dry():
    return os.environ.get("VDOS_DRY") == "1"


def _cap(s):
    return " ".join(w[:1].upper() + w[1:] for w in str(s).split())


def _contacts():
    try:
        return _json.load(open(os.path.join(STATE, "contacts.json")))
    except Exception:
        return {}


def _phone(raw):
    """WhatsApp's form of a number: digits with the country code (India's 91 added to a 10-digit number)"""
    d = _re.sub(r"\D", "", str(raw))
    if len(d) == 10 and d[0] in "6789":
        return "91" + d
    if len(d) == 11 and d.startswith("0"):
        return "91" + d[1:]
    if 11 <= len(d) <= 15 and not d.startswith("0"):
        return d
    return None


def _find_contact(name):
    """(display name, number) from ~/.vdos/contacts.json, else from the Mac's Contacts (the local vdos-contacts helper)"""
    n = name.lower().strip()
    for k, v in _contacts().get("people", {}).items():
        kl = k.lower()
        if kl == n or kl.split(" ")[0] == n:
            p = _phone(v)
            if p:
                return _cap(k), p
    helper = os.environ.get("VDOS_CONTACTS")
    if helper and os.path.exists(helper) and not _dry():
        try:
            r = subprocess.run([helper], input=name + "\n", capture_output=True, text=True, timeout=20)
            for c in _json.loads(r.stdout.strip() or "[]"):
                for ph in c.get("phones", []):
                    p = _phone(ph)
                    if p:
                        return c.get("name", _cap(name)), p
        except Exception:
            pass
    return None


def _names(who):
    """the people in "rohan and ravi", "to nila", or a group from contacts.json ("everyone" = the group "default")"""
    book = _contacts()
    groups = book.get("groups", {})
    lo = " " + str(who).lower() + " "
    cut = max(lo.rfind(" to "), lo.rfind(" with "))
    if cut >= 0:
        lo = lo[lo.index(" ", cut + 1):]
    out = []
    for part in _re.split(r"\s*(?:,|&|\+|\band\b)\s*", lo.strip()):
        n = " ".join(w for w in part.split() if w not in NAMESKIP).strip()
        if not n:
            continue
        g = "default" if n in ("contacts", "everyone", "all") else n
        if g in groups:
            out += list(groups[g])
        elif g != "default":
            out.append(n)
    return out


def _autosend():
    try:
        return bool(_json.load(open(os.path.join(STATE, "settings.json"))).get("whatsapp_autosend"))
    except Exception:
        return False


def _record_send(name, number):
    """who vdos messaged (name, number, time; never what), so vdos can watch for their reply"""
    f = os.path.join(STATE, "recent-sends.json")
    try:
        rows = _json.load(open(f))
    except Exception:
        rows = []
    rows = [r for r in rows if str(r[0]).lower() != name.lower()] + [[name, number, _time.time() * 1000]]
    with open(f, "w") as fh:
        _json.dump(rows[-50:], fh)
    os.chmod(f, 0o600)


def _whatsapp_script(url):
    go = f'set URL of t to "{url}"\n' if url else ""
    first = url or "https://web.whatsapp.com/"
    return "\n".join([
        'tell application "Google Chrome"', "  set keep to missing value", "  repeat with w in windows", "    set n to count of tabs of w",
        "    repeat with i from n to 1 by -1", "      set t to tab i of w", '      if (URL of t) starts with "https://web.whatsapp.com" then',
        "        if keep is missing value then", "          set keep to t", "          " + go + "          set active tab index of w to i",
        "          set index of w to 1", "        else", "          close t", "        end if", "      end if", "    end repeat", "  end repeat",
        "  if keep is missing value then", "    if (count of windows) = 0 then make new window",
        '    tell window 1 to make new tab with properties {URL:"' + first + '"}', "  end if", "  activate", "end tell"])


def _open_whatsapp(url=None):
    """one WhatsApp Web tab only: reuse it, close the extras, open one if there is none (the url holds only digits and encoded text)"""
    out = osa(_whatsapp_script(url))
    if "error" in out.lower() and "execution" in out.lower():
        run_tool("/usr/bin/open", "-a", "Google Chrome", url or "https://web.whatsapp.com/")


def _desk(path, body, timeout=150):
    import urllib.request as _u
    token = open(os.path.join(STATE, "token")).read().strip()
    q = _u.Request(DESK + path, data=_json.dumps(body).encode(), headers={"X-VDOS-Token": token, "Content-Type": "application/json"})
    return _json.load(_u.urlopen(q, timeout=timeout))


def _bridge(job, claim_s, done_s):
    """give the bridge one job at the desk and wait: its report, or None when no bridge took it"""
    try:
        r = _desk("/job", {"job": job, "claim": claim_s, "done": done_s}, timeout=done_s + 15)
    except Exception:
        return None
    res = r.get("result") if r.get("taken") else None
    if res and not res.get("ok"):                                   # for fixing the bridge: its reason and the page's button words (the
        try:                                                        # bridge leaves out names and numbers), kept on this Mac only
            with open(os.path.join(STATE, "bridge-diag.json"), "w") as f:
                _json.dump({"at": _time.strftime("%Y-%m-%d %H:%M:%S"), "kind": job.get("kind"), "reason": res.get("reason"), "labels": res.get("labels")}, f)
        except OSError:
            pass
    return res


def _human_size(n):
    for u in ("B", "KB", "MB", "GB"):
        if n < 1024 or u == "GB":
            return f"{n:.0f} {u}" if u == "B" else f"{n:.1f} {u}"
        n /= 1024


@action(dry_ok=True, risk="message", kind="whatsapp", reads=False)
def whatsapp_send_message(person: str, text: str):
    """Send a WhatsApp message to one or more people from your contacts.
    person: who gets it (names, with "and" between them)
    text: the message"""
    names = _names(person)
    if not names:
        raise RuntimeError('Who should get it? Name them, like "send hi to Ravi".')
    lines, failed = [], False
    for n in names:
        c = _find_contact(n)
        if not c:
            lines.append(f'No WhatsApp number for {_cap(n)} yet: say "save {_cap(n)} 98765 43210".'); failed = True
            continue
        name, num = c
        url = f"https://web.whatsapp.com/send?phone={num}&text=" + urllib.parse.quote(text)
        if _dry():
            lines.append(f"(dry run) would open {name} (+{num})" + (" and press Send" if _autosend() else "") + f" with: {text}")
            continue
        _open_whatsapp(url)
        _record_send(name, num)
        if not _autosend():
            lines.append(f"WhatsApp Web is open for {name} with: {text}\nPress Enter in WhatsApp to send it.")
            continue
        r = _bridge({"kind": "send", "phone": num, "name": name, "text": text}, 12, 30)
        if r and r.get("ok"):
            lines.append(f"Sent to {name} on WhatsApp: {text}")
        else:
            why = r.get("reason") if r else "the vdos bridge did not take it: reload it in chrome://extensions and refresh WhatsApp Web"
            lines.append(f"I couldn't press Send for {name}. {_cap(why)}.\nWhatsApp Web is open with the message typed: press Enter there."); failed = True
    if failed:
        raise RuntimeError("\n".join(lines))
    return "\n".join(lines)


@action(dry_ok=True, risk="message", kind="whatsapp", reads=False)
def whatsapp_call(person: str, video: bool = False):
    """Call someone on WhatsApp: a voice call, or a video call.
    person: who to call
    video: true for a video call"""
    names = _names(person)
    if not names:
        raise RuntimeError('Call whom? Say a name, like "call Ravi".')
    c = _find_contact(names[0])
    if not c:
        raise RuntimeError(f'I don\'t have a WhatsApp number for {_cap(names[0])}. Say "save {_cap(names[0])} 98765 43210", then ask again.')
    name, num = c
    kind = "video call" if video else "call"
    also = f"\n(One call at a time: this one is to {name}.)" if len(names) > 1 else ""
    if _dry():
        return f"(dry run) would {kind} {name} (+{num}) on WhatsApp{also}"
    _open_whatsapp(f"https://web.whatsapp.com/send?phone={num}")
    r = _bridge({"kind": "call", "phone": num, "name": name, "video": bool(video)}, 12, 32)
    if r and r.get("ok"):
        return f"Calling {name} on WhatsApp{' (video)' if video else ''}. If Chrome asks to use the microphone{' or camera' if video else ''}, click Allow.{also}"
    why = r.get("reason") if r else "the vdos bridge did not take it: reload it in chrome://extensions and refresh WhatsApp Web"
    raise RuntimeError(f"WhatsApp Web is open on {name}'s chat. Press the {'camera' if video else 'phone'} icon at the top to {kind} ({why}).")


@action(dry_ok=True, risk="message", kind="whatsapp", reads=False)
def whatsapp_send_file(person: str, path: str):
    """Send a file to someone on WhatsApp (a document, photo, video...).
    person: who gets it
    path: the file to send"""
    p = os.path.expanduser(str(path))
    if not os.path.isfile(p):
        if _dry() and p.startswith("/"):                            # a dry run: the step before (a screenshot) did not make its file
            c = _find_contact((_names(person) or [str(person)])[0])
            return f"(dry run) would send “{os.path.basename(p)}” (the file the step before makes) to {f'{c[0]} (+{c[1]})' if c else _cap(person)} on WhatsApp"
        raise RuntimeError(f"There is no file at {path}.")
    size = os.path.getsize(p)
    if size > 64 * 1024 * 1024:
        raise RuntimeError(f"{os.path.basename(p)} is {_human_size(size)}: over 64 MB, too big to send this way.")
    names = _names(person)
    if not names:
        raise RuntimeError("Who should get the file? Name them.")
    c = _find_contact(names[0])
    if not c:
        raise RuntimeError(f'No WhatsApp number for {_cap(names[0])} yet: say "save {_cap(names[0])} 98765 43210".')
    name, num = c
    fname = os.path.basename(p)
    if _dry():
        return f"(dry run) would send “{fname}” ({_human_size(size)}) to {name} (+{num}) on WhatsApp"
    try:
        token = _desk("/file-token", {"path": p}, timeout=10)["token"]
    except Exception:
        raise RuntimeError("The vdos desk (the map server) is not running, so the bridge cannot get the file.")
    _open_whatsapp(f"https://web.whatsapp.com/send?phone={num}")
    _record_send(name, num)
    press = _autosend()
    r = _bridge({"kind": "file", "phone": num, "name": name, "file": token, "filename": fname, "size": size, "press": press}, 12, 90)
    if r and r.get("ok"):
        return f"Sent “{fname}” to {name} on WhatsApp." if press else f"“{fname}” is attached in {name}'s chat: press Send in WhatsApp."
    why = r.get("reason") if r else "the vdos bridge did not take it: reload it in chrome://extensions and refresh WhatsApp Web"
    raise RuntimeError(f"I couldn't send “{fname}” to {name} ({why}). WhatsApp Web is open on the chat: drag the file in from {os.path.dirname(p)}.")


@action(dry_ok=True, risk="safe", kind="whatsapp", reads=False)
def whatsapp_open(person: str = None):
    """Open WhatsApp Web (one tab), on someone's chat if a name is given.
    person: whose chat to open (optional)"""
    if person:
        c = _find_contact((_names(person) or [person])[0])
        if not c:
            raise RuntimeError(f"No WhatsApp number for {_cap(person)} yet.")
        if not _dry():
            _open_whatsapp(f"https://web.whatsapp.com/send?phone={c[1]}")
        return ("(dry run) would open " if _dry() else "WhatsApp Web is open on ") + f"{c[0]}'s chat."
    if not _dry():
        _open_whatsapp(None)
    return "(dry run) would bring WhatsApp Web forward" if _dry() else "WhatsApp Web is in front."


def _last_meet():
    try:
        m = _json.load(open(os.path.join(STATE, "last-meet.json")))
        return m if _time.time() - m.get("at", 0) < 600 else None
    except Exception:
        return None


@action(dry_ok=True, risk="safe", kind="meet", reads=False)
def meet_new():
    """Create a new Google Meet in Chrome and copy its link (a meeting made in the last 10 minutes is used again)."""
    if _dry():
        return "(dry run) would create a Google Meet; its link would be like https://meet.google.com/abc-defg-hij"
    last = _last_meet()
    if last:
        copy_text("Join my Google Meet: " + last["link"])
        return f"Using your meeting from {int((_time.time() - last['at']) // 60)} min ago: {last['link']} (copied)"
    run_tool("/usr/bin/open", "-a", "Google Chrome", "https://meet.google.com/new")
    link = None
    for _ in range(30):
        _time.sleep(0.7)
        url = osa('tell application "Google Chrome" to get URL of active tab of front window')
        m = _re.match(r"^https://meet\.google\.com/[a-z]{3}-[a-z]{4}-[a-z]{3}", url)
        if m:
            link = m.group(); break
        if "-1743" in url or "not authori" in url.lower():
            raise RuntimeError("vdos may not read Chrome yet: allow it in System Settings > Privacy & Security > Automation > vdos > Google Chrome")
    if not link:
        raise RuntimeError("Chrome opened Google Meet, but no meeting link appeared. Are you signed in to Google in Chrome?")
    with open(os.path.join(STATE, "last-meet.json"), "w") as fh:
        _json.dump({"link": link, "at": _time.time()}, fh)
    copy_text("Join my Google Meet: " + link)
    return f"Your new Google Meet: {link} (copied, and ready to send on WhatsApp)"


@action(dry_ok=True, risk="message", kind="meet", reads=False)
def meet_share(person: str):
    """Make a Google Meet (or use the one from the last 10 minutes) and send its link to people on WhatsApp.
    person: who gets the link"""
    made = meet_new()
    link = _re.search(r"https://meet\.google\.com/[a-z]{3}-[a-z]{4}-[a-z]{3}", made).group()
    return made + "\n" + whatsapp_send_message(person, "Join my Google Meet: " + link)


SONG_SKIP = {"song", "songs", "by", "the", "a", "from", "track", "music"}


def _song_words(s):
    return [w for w in _re.sub(r"[^\w ]", " ", _re.sub(r"\(.*?\)|\[.*?\]", " ", s.lower())).split() if w]


def _free_lookup(q):
    """(spotify uri, "title by artist") or None: Apple's song search names the track, ListenBrainz gives its Spotify id; kept only
    if every word of the title was said, and every word said is in the title or the artist"""
    import urllib.request as _u
    said = [w for w in _song_words(q) if w not in SONG_SKIP]
    get = lambda url: _json.load(_u.urlopen(_u.Request(url, headers={"User-Agent": "vdos/0.1 (local music helper)"}), timeout=8))
    try:
        r = get("https://itunes.apple.com/search?entity=song&limit=3&country=IN&term=" + urllib.parse.quote(q))
        for t in r.get("results", []):
            title, artist, album = t.get("trackName", ""), t.get("artistName", ""), t.get("collectionName", "")
            tw, both = _song_words(title), _song_words(title + " " + artist)
            if not tw or not set(tw) <= set(said) or not set(said) <= set(both):
                continue
            clean = _re.sub(r"\s*[\(\[].*?[\)\]]", "", title).strip()
            first = _re.split(r"\s*(?:,|&| x | feat\.? )\s*", artist)[0].strip()
            for a, al, ti in ((artist, album, title), (first, _re.sub(r"\s*[\(\[].*?[\)\]]", "", album).strip(), clean), (first, "", clean)):
                lb = get("https://labs.api.listenbrainz.org/spotify-id-from-metadata/json?artist_name=" + urllib.parse.quote(a)
                         + "&release_name=" + urllib.parse.quote(al) + "&track_name=" + urllib.parse.quote(ti))
                if isinstance(lb, list) and lb and lb[0].get("spotify_track_ids"):
                    return "spotify:track:" + lb[0]["spotify_track_ids"][0], f"{clean} by {artist}"
    except Exception:
        pass
    return None


@action(dry_ok=True, risk="safe", kind="music", reads=False)
def spotify_play_song(song: str):
    """Play a song on Spotify: finds the exact track by its name (and artist), then starts it.
    song: the song, like kesariya or shape of you by ed sheeran"""
    q = _re.sub(r"\s+", " ", _re.sub(r"[^\w '&,.-]", " ", str(song))).strip()
    if not q:
        raise RuntimeError("Which song?")
    found = _free_lookup(q)
    if found and _re.fullmatch(r"spotify:track:[A-Za-z0-9]{22}", found[0]):
        uri, label = found
        link = "https://open.spotify.com/track/" + uri.split(":")[-1]
        if _dry():
            return f"(dry run) would play {label} on Spotify. {link}"
        out = osa(f'tell application "Spotify" to play track "{uri}"')
        if "-1743" in out or "not authori" in out.lower():
            raise RuntimeError("vdos may not control Spotify yet: allow it in System Settings > Privacy & Security > Automation > vdos > Spotify")
        return f"Playing {label} on Spotify. {link}"
    if not _dry():
        open_url("spotify:search:" + urllib.parse.quote(q))
    return f"Spotify is open on “{q}”: tap play. I could not find this exact song to start it myself."


@action(risk="safe", kind="music", reads=True)
def now_playing():
    """The song playing now (on Spotify or Music): its name, the artist and its link; the song that is on."""
    for bid in ("com.spotify.client", "com.apple.Music"):          # asked only if it is already open: nothing is launched
        out = osa(f'if application id "{bid}" is running then\ntell application id "{bid}"\nif player state is stopped then return ""\n'
                  'set t to current track\nset i to ""\ntry\nset i to id of t\nend try\n'
                  'return (name of t) & tab & (artist of t) & tab & (i as text)\nend tell\nend if\nreturn ""')
        if not out or "execution error" in out or "\t" not in out:
            continue
        name, artist, ident = (out.split("\t") + ["", ""])[:3]
        kind = ident.split(":")
        link = f" https://open.spotify.com/{kind[1]}/{kind[2]}" if len(kind) == 3 and kind[0] == "spotify" else ""
        return (name.strip() + (f" by {artist.strip()}" if artist.strip() else "") + link).strip()
    raise RuntimeError("Nothing is playing on Spotify or Music.")


@action(dry_ok=True, risk="safe", kind="system", reads=False)
def copy_text(text: str):
    """Copy text to the clipboard.
    text: what to copy"""
    if _dry():
        return f"(dry run) would copy: {text}"
    subprocess.run(["pbcopy"], input=str(text), text=True, timeout=5)
    return f"Copied: {text}"


@action(dry_ok=True, risk="confirm", kind="contacts", reads=False)
def save_contact(name: str, number: str):
    """Save someone's WhatsApp number for vdos (kept in ~/.vdos/contacts.json on this Mac).
    name: whose number
    number: the phone number"""
    num = _phone(number)
    nm = _re.sub(r"\s+", " ", _re.sub(r"\b(save|number|as|is|of|contact|whatsapp|for|on|in|his|her|my)\b", " ", _re.sub(r"\bwhats\s*app\b", " ", str(name).lower()))).strip()
    if not num:
        raise RuntimeError('Say it like "save Ravi 98765 43210".')
    if not nm:
        raise RuntimeError("Whose number is it?")
    if _dry():
        return f"(dry run) would save {_cap(nm)}: +{num}"
    c = _contacts()
    c.setdefault("people", {})[nm] = num
    f = os.path.join(STATE, "contacts.json")
    with open(f, "w") as fh:
        _json.dump(c, fh, indent=1)
    os.chmod(f, 0o600)
    return f"Saved {_cap(nm)}: +{num}"
