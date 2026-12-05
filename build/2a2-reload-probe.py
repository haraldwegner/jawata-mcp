#!/usr/bin/env python3
"""28h-bugfixes Phase 2a_2, P0: does an agent program reload its own session in a NEW process?

For each program: process 1 opens a session and is told a random word; the process is ended. Process 2 asks session/load for that
session id, then asks for the word. A program that answers the word reloaded its session; one that does not, or refuses the load, did
not. Two short prompts per program, in an empty throwaway folder, no MCP servers, every permission request refused.

Usage: build/2a2-reload-probe.py <name> <command> [args...]   -- prints one JSON line with the result.
"""
import json, os, random, string, subprocess, sys, tempfile, threading, queue, time

TIMEOUT = 180


class Agent:
    def __init__(self, command, cwd):
        self.proc = subprocess.Popen(command, cwd=cwd, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
        self.lines = queue.Queue()
        self.next_id = 0
        threading.Thread(target=self._read, daemon=True).start()

    def _read(self):
        for line in self.proc.stdout:
            self.lines.put(line)
        self.lines.put(None)

    def send(self, message):
        self.proc.stdin.write(json.dumps(message) + "\n")
        self.proc.stdin.flush()

    def request(self, method, params, text=None):
        """Sends a request and waits for its answer; agent text chunks are appended to `text`; a request from the agent is refused."""
        self.next_id += 1
        my_id = self.next_id
        self.send({"jsonrpc": "2.0", "id": my_id, "method": method, "params": params})
        deadline = time.time() + TIMEOUT
        while time.time() < deadline:
            try:
                line = self.lines.get(timeout=max(0.1, deadline - time.time()))
            except queue.Empty:
                break
            if line is None:
                return {"error": {"message": "the process ended"}}
            try:
                msg = json.loads(line)
            except ValueError:
                continue
            if msg.get("id") == my_id and ("result" in msg or "error" in msg):
                return msg
            if "method" in msg and "id" in msg:
                # a request of the agent's own (a permission, a file read): refused
                if msg["method"] == "session/request_permission":
                    self.send({"jsonrpc": "2.0", "id": msg["id"], "result": {"outcome": {"outcome": "cancelled"}}})
                else:
                    self.send({"jsonrpc": "2.0", "id": msg["id"], "error": {"code": -32601, "message": "not offered by this probe"}})
                continue
            update = msg.get("params", {}).get("update", {})
            if text is not None and update.get("sessionUpdate") == "agent_message_chunk":
                text.append(update.get("content", {}).get("text", ""))
        return {"error": {"message": "no answer within %d s" % TIMEOUT}}

    def end(self):
        try:
            self.proc.terminate()
            self.proc.wait(timeout=10)
        except Exception:
            self.proc.kill()


def initialize(agent):
    answer = agent.request("initialize", {"protocolVersion": 1, "clientCapabilities": {"fs": {"readTextFile": False, "writeTextFile": False}, "terminal": False}})
    return answer.get("result", {}).get("agentCapabilities", {}).get("loadSession"), answer


def main():
    name, command = sys.argv[1], sys.argv[2:]
    word = "probe-" + "".join(random.choice(string.ascii_lowercase) for _ in range(8))
    result = {"program": name, "command": command, "word": word}
    with tempfile.TemporaryDirectory(prefix="jawata-2a2-probe-") as cwd:
        first = Agent(command, cwd)
        try:
            result["loadSessionClaimed"], _ = initialize(first)
            opened = first.request("session/new", {"cwd": cwd, "mcpServers": []})
            session = opened.get("result", {}).get("sessionId")
            result["sessionId"] = session
            if not session:
                result["outcome"] = "no session opened: " + json.dumps(opened.get("error"))[:300]
                print(json.dumps(result))
                return
            said = []
            told = first.request("session/prompt", {"sessionId": session, "prompt": [{"type": "text",
                "text": "Remember this word for later: " + word + ". Do not use any tool. Answer only: noted"}]}, said)
            result["firstAnswer"] = "".join(said)[:200] or json.dumps(told.get("error"))[:200]
        finally:
            first.end()
        second = Agent(command, cwd)
        try:
            result["loadSessionClaimedAgain"], _ = initialize(second)
            replay = []
            loaded = second.request("session/load", {"sessionId": session, "cwd": cwd, "mcpServers": []}, replay)
            result["loadError"] = loaded.get("error", {}).get("message") if "error" in loaded else None
            said = []
            asked = second.request("session/prompt", {"sessionId": session, "prompt": [{"type": "text",
                "text": "Which word did I ask you to remember earlier in this conversation? Do not use any tool. Answer with the word only, or 'none'."}]}, said)
            answer = "".join(said)
            result["secondAnswer"] = answer[:200] or json.dumps(asked.get("error"))[:200]
            result["reloaded"] = word in answer
        finally:
            second.end()
    print(json.dumps(result))


if __name__ == "__main__":
    main()
