#!/usr/bin/env node
// A stand-in for the Claude Code CLI in the server's tests: FAKE_CLAUDE picks what it does. With
// `--input-format stream-json` (a recipe read from photos) it reads one user message of content
// blocks and answers in stream-json lines, as the real CLI does (checked against Claude Code 2.1).
import { writeFileSync } from "node:fs";
let input = "";
process.stdin.on("data", (d) => (input += d));
process.stdin.on("end", () => {
  const mode = process.env.FAKE_CLAUDE ?? "ok";
  if (process.env.FAKE_CLAUDE_PID_FILE) writeFileSync(process.env.FAKE_CLAUDE_PID_FILE, String(process.pid));
  const args = process.argv.slice(2);
  const opt = (name) => (args.includes(name) ? args[args.indexOf(name) + 1] : undefined);
  const schema = JSON.parse(opt("--json-schema"));
  const streamed = opt("--input-format") === "stream-json";
  if (streamed && (opt("--output-format") !== "stream-json" || !args.includes("--verbose"))) {
    // What the real CLI says.
    process.stderr.write("Error: --input-format=stream-json requires output-format=stream-json.\n");
    process.exit(1);
  }
  if (mode === "slow") return setTimeout(() => undefined, 60_000);
  if (mode === "fail") {
    process.stderr.write("boom\n");
    process.exit(1);
  }
  const text = mode === "huge" ? "x".repeat(200_001) : undefined;
  let echo = input;
  let images;
  if (streamed) {
    const lines = input.split("\n").filter((l) => l.trim());
    const msg = JSON.parse(lines[0]);
    const content = msg.message.content;
    echo = content.filter((b) => b.type === "text").map((b) => b.text).join(" | ");
    images = content.filter((b) => b.type === "image").map((b) => ({ type: b.source.type, mediaType: b.source.media_type, bytes: Buffer.from(b.source.data, "base64").length }));
  }
  const result = {
    type: "result", subtype: "success", is_error: false,
    ...(text ? { result: text } : { structured_output: { echo, schemaType: schema.type, tools: opt("--tools"), ...(images ? { images } : {}) } }),
    modelUsage: { "fake-claude-1": {} },
  };
  if (!streamed) return process.stdout.write(JSON.stringify(result));
  process.stdout.write(JSON.stringify({ type: "system", subtype: "init", model: "fake-claude-1" }) + "\n");
  process.stdout.write(JSON.stringify({ type: "assistant", message: { content: [{ type: "text", text: "{}" }] } }) + "\n");
  if (mode === "noresult") return;
  process.stdout.write(JSON.stringify(result) + "\n");
});
