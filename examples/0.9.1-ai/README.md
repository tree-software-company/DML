# How to test: AI with prompt (0.9.1)

Run every command from the repository root.

## 1. Build the jar

```bash
./gradlew shadowJar
```

## 2. Run the main example

`ai.dml` asks a local Ollama model. Without a running AI server you see the two safeguards:

```bash
java -jar build/libs/DML-all.jar -r dml examples/0.9.1-ai/ai.dml
```

Result:

```
Error: prompt needs network access: run dml with --allow-ai
```

Network access is off until you allow it. With the flag but no server running:

```bash
java -jar build/libs/DML-all.jar -r dml examples/0.9.1-ai/ai.dml --allow-ai
```

Result:

```
Error: AI request failed: could not connect to the AI server
```

The error names the problem but not the address. To get a real reply, install Ollama from https://ollama.com, then run:

```bash
ollama pull llama3.2
java -jar build/libs/DML-all.jar -r dml examples/0.9.1-ai/ai.dml --allow-ai
```

Result: `language = DML` followed by `answer = ` and the reply of the model. The reply is different on every run, which is why `ai.dml` has no `.out` file. LM Studio (`http://localhost:1234/v1/chat/completions`) and llama.cpp (`http://localhost:8080/v1/chat/completions`) work the same way after changing `AI_API_URL` and `AI_MODEL` in `ai.dml`.

## 3. See the other behaviours

| Command | Result |
| --- | --- |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-ai/settings.dml` | `app = tree`: `AI_API_URL` and `AI_MODEL` are settings, not variables, so they are not printed and nothing is sent |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-ai/prompt-disabled.dml` | `Error: prompt needs network access: run dml with --allow-ai` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-ai/prompt-no-url.dml --allow-ai` | `Error: prompt needs an AI server: call AI_API_URL(...) first` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-ai/prompt-no-model.dml --allow-ai` | `Error: prompt needs a model: call AI_MODEL(...) first` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-ai/prompt-empty.dml --allow-ai` | `Error: prompt text must not be empty` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-ai/prompt-wrong-args.dml --allow-ai` | `Error: prompt expects 1 argument: the text sent to the AI` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-ai/url-scheme.dml` | `Error: AI_API_URL must start with https:// or http://` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-ai/url-remote-http.dml` | `Error: AI_API_URL must use https; http is allowed only for localhost, 127.0.0.1 and [::1]` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-ai/url-credentials.dml` | `Error: AI_API_URL must not contain a user name or password`, without repeating the password |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-ai/model-invalid.dml` | `Error: AI_MODEL expects a name of 1 to 200 characters: letters, digits and . _ : / -` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-ai/key-invalid.dml` | `Error: AI_API_KEY expects a key of 1 to 1000 visible ASCII characters`, without repeating the key |
| `java -jar build/libs/DML-all.jar -r json examples/0.9.1-ai/data.json --allow-ai` | `Error: --allow-ai works only when running a .dml file` |

None of these commands connects to the network: every check runs before a request is sent.

Run every case of this folder and compare each result with the `.out` file of the same name:

```bash
for f in examples/0.9.1-ai/*.dml; do [ -f "${f%.dml}.out" ] || continue; echo "== $f"; java -jar build/libs/DML-all.jar -r dml "$f"; done
```

Cases with a `.args` file take the arguments from that file, with `{dir}` replaced by `examples/0.9.1-ai`. The loop above runs their `.dml` files without `--allow-ai`, so `prompt-empty`, `prompt-no-model` and `prompt-no-url` print `Error: prompt needs network access: run dml with --allow-ai` there; the table shows them with their arguments.

## 4. Check a real reply without installing a model

```bash
./gradlew test --tests DMLAiSecurityTest
```

Result: `BUILD SUCCESSFUL`. The 20 tests start a local HTTP server on `127.0.0.1` that answers like a Chat Completions server and check that:

- `prompt` returns the reply into a `string` and sends the model and the message;
- the key is sent only after `AI_API_KEY` and never appears in `-r dml`, `-w json` or `-w yaml`;
- nothing is sent without `--allow-ai`, and `DMLInterpreter` never connects;
- unsafe URLs, redirects, HTTP errors, timeouts, replies over 1 MiB and malformed replies stop with an error that has no URL, key, prompt or reply in it;
- a loop stops after 20 requests, and a reply with quotes and `;` stays one string value.

## 5. Check everything automatically

```bash
./gradlew test
```

Result: `BUILD SUCCESSFUL`. Every case in this folder is compared with its `.out` file, together with all other tests. A failing case names its file and the command that reproduces it.
