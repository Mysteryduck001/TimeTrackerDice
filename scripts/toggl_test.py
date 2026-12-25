#!/usr/bin/env python3
"""Phase 4: find out how Toggl Track behaves before building the Android app.

    python3 scripts/toggl_test.py              run the experiment
    python3 scripts/toggl_test.py status       show the running entry
    python3 scripts/toggl_test.py start TEXT   start an entry
    python3 scripts/toggl_test.py stop         stop the running entry

The API token (bottom of your Toggl profile page) is asked for, or read from
TOGGL_API_TOKEN. It is never stored.
"""

import argparse
import base64
import getpass
import json
import os
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timedelta, timezone

API = "https://api.track.toggl.com/api/v9"


class ApiError(Exception):
    pass


class Toggl:
    def __init__(self, token):
        self.auth = "Basic " + base64.b64encode(f"{token}:api_token".encode()).decode()
        self.quota = {}

    def request(self, method, path, body=None):
        request = urllib.request.Request(
            API + path,
            data=None if body is None else json.dumps(body).encode(),
            headers={"Authorization": self.auth, "Content-Type": "application/json"},
            method=method,
        )
        time.sleep(1)  # Toggl asks for at most one request per second.
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                # Separate quotas apply to /me and to workspaces.
                remaining = response.headers.get("X-Toggl-Quota-Remaining")
                if remaining is not None:
                    self.quota["/me" if path.startswith("/me") else "workspace"] = remaining
                text = response.read()
        except urllib.error.HTTPError as error:
            hint = {401: "Check the API token.", 403: "Check the API token."}.get(error.code, "")
            if error.code == 402:
                wait = error.headers.get("X-Toggl-Quota-Resets-In", "?")
                hint = f"Hourly request limit reached, try again in {wait} seconds."
            detail = error.read().decode(errors="replace").strip()
            raise ApiError(f"{method} {path}: HTTP {error.code}. {hint} {detail}") from None
        except urllib.error.URLError as error:
            raise ApiError(f"Cannot reach Toggl: {error.reason}") from None
        return json.loads(text) if text.strip() else None

    def workspace_id(self):
        return self.request("GET", "/me")["default_workspace_id"]

    def current(self):
        return self.request("GET", "/me/time_entries/current")

    def get(self, entry_id):
        return self.request("GET", f"/me/time_entries/{entry_id}")

    def create(self, workspace, description, start, stop=None):
        """Without a stop time, the entry is left running."""
        body = {
            "created_with": "tracker-dice",
            "workspace_id": workspace,
            "description": description,
            "start": timestamp(start),
            "duration": -1,
        }
        if stop:
            body["stop"] = timestamp(stop)
            body["duration"] = int((stop - start).total_seconds())
        return self.request("POST", f"/workspaces/{workspace}/time_entries", body)

    def stop(self, entry):
        path = f"/workspaces/{entry['workspace_id']}/time_entries/{entry['id']}/stop"
        return self.request("PATCH", path)

    def set_stop(self, entry, stop):
        path = f"/workspaces/{entry['workspace_id']}/time_entries/{entry['id']}"
        body = {"workspace_id": entry["workspace_id"], "stop": timestamp(stop)}
        return self.request("PUT", path, body)

    def delete(self, entry):
        path = f"/workspaces/{entry['workspace_id']}/time_entries/{entry['id']}"
        self.request("DELETE", path)


def timestamp(moment):
    return moment.strftime("%Y-%m-%dT%H:%M:%SZ")


def parse(text):
    return datetime.fromisoformat(text.replace("Z", "+00:00"))


def is_running(entry):
    return entry["duration"] < 0


def seconds_apart(a, b):
    return abs((a - b).total_seconds())


def describe_previous(previous, new_start, requested_at):
    """What happened to the running entry when a backdated one was started."""
    if is_running(previous):
        return "It KEEPS RUNNING next to the new one. The app must stop it."
    stop = parse(previous["stop"])
    if seconds_apart(stop, new_start) <= 2:
        return "It was stopped at the START TIME of the new entry. Backdating works."
    if seconds_apart(stop, requested_at) <= 15:
        return ("It was stopped NOW, not at the new start time, so they overlap. "
                "The app must set the stop time.")
    return f"It was stopped at an unexpected time: {previous['stop']}"


def experiment(toggl, keep):
    workspace = toggl.workspace_id()
    running = toggl.current()
    if running:
        raise ApiError(f"'{running.get('description')}' is running and the experiment "
                       "would stop it. Stop it first, then run this again.")

    created = []
    now = datetime.now(timezone.utc).replace(microsecond=0)
    ago = lambda minutes: now - timedelta(minutes=minutes)
    try:
        print("\n1. Start entry A, backdated 20 minutes")
        first = toggl.create(workspace, "tracker-dice test A", ago(20))
        created.append(first)
        print("   started")

        print("2. Start entry B, backdated 10 minutes, without stopping A")
        requested_at = datetime.now(timezone.utc)
        second = toggl.create(workspace, "tracker-dice test B", ago(10))
        created.append(second)
        print("   A: " + describe_previous(toggl.get(first["id"]), ago(10), requested_at))

        print("3. Stop B, backdated 5 minutes (turning to 'off' while out of range)")
        try:
            stopped = toggl.set_stop(second, ago(5))
            if not is_running(stopped) and seconds_apart(parse(stopped["stop"]), ago(5)) <= 2:
                print("   works: B stopped 5 minutes ago")
            else:
                print(f"   NOT as asked: stop={stopped['stop']}, duration={stopped['duration']}")
        except ApiError as error:
            print(f"   FAILED: {error}")

        print("4. Add a finished entry in the past while another one is running")
        third = toggl.create(workspace, "tracker-dice test C", ago(2))
        created.append(third)
        created.append(toggl.create(workspace, "tracker-dice test D", ago(40), ago(30)))
        if is_running(toggl.get(third["id"])):
            print("   works: the running entry is left alone")
        else:
            print("   NOTE: it stopped the running entry")
    finally:
        if keep:
            print("\nTest entries kept: delete them in Toggl when you are done.")
        else:
            print("\nDeleting the test entries")
            for entry in created:
                try:
                    toggl.delete(entry)
                except ApiError as error:
                    print(f"   delete '{entry['description']}' yourself: {error}")


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("command", nargs="?", default="experiment",
                        choices=["experiment", "status", "start", "stop"])
    parser.add_argument("description", nargs="?", help="text for 'start'")
    parser.add_argument("--keep", action="store_true",
                        help="keep the experiment's entries, to look at them in Toggl")
    args = parser.parse_args()
    if args.command == "start" and not args.description:
        parser.error("start needs a description")

    token = os.environ.get("TOGGL_API_TOKEN") or getpass.getpass("Toggl API token: ")
    toggl = Toggl(token.strip())
    try:
        if args.command == "experiment":
            experiment(toggl, args.keep)
        elif args.command == "start":
            toggl.create(toggl.workspace_id(), args.description, datetime.now(timezone.utc))
            print(f"Started '{args.description}'")
        else:
            running = toggl.current()
            if not running:
                print("Nothing is running")
            elif args.command == "stop":
                toggl.stop(running)
                print(f"Stopped '{running.get('description')}'")
            else:
                print(f"Running: '{running.get('description')}' since {running['start']}")
    except ApiError as error:
        sys.exit(str(error))
    finally:
        if toggl.quota:
            print("Requests left this hour: " +
                  ", ".join(f"{kind} {left}" for kind, left in toggl.quota.items()))


if __name__ == "__main__":
    main()
