# Private backend

## Why

The AI mentor will know a lot about the user: habits, struggles, psychology, tastes. The optional server and the hosted AI plan shouldn't make any of that readable by the project owner, a cloud admin, or anyone who subpoenas them. The goal is the same as Signal's: the server can't read user content, and anyone can check that.

## Idea dropped: a backend in each user's own cloud

The idea was an open "single cloud" service that creates a cloud account (AWS, Cloudflare, Hetzner and so on) for each user, and Kemanda deploys its backend there.

- Pieces exist, but not the whole. "Bring your own cloud" platforms ([Nuon](https://techcrunch.com/2024/12/17/nuon-helps-companies-deploy-their-software-into-their-customers-cloud-accounts), [Northflank](https://northflank.com/blog/customer-deployment-platform)) deploy into customers' clouds, but only for businesses. Each cloud has a one-click deploy button, but only into an account the user already has. Sandstorm, Cloudron, Umbrel and YunoHost install apps on your own server, and Sandstorm aimed at this exact vision and failed commercially. [Solid](https://solidproject.org/about) and remoteStorage are open protocols for user-owned data, and few people use them.
- Clouds require each account holder to sign up themselves, with ID and card checks. A service that creates accounts for users becomes their admin, which defeats the point.
- It doesn't remove the need for trust. Kemanda still ships the code and its updates, the cloud's staff can still reach the data, and the AI provider still sees the prompts.
- Ordinary users would take on bills, outages, and a cloud console that can be phished.

Self-hosting the server stays an option for people who want it (see "Deploying the server" in the [vision](../../README.md)).

## Direction

1. Local-first: the mentor's memory and the user's data live on the phone, encrypted. The phone-only mode already works this way.
2. End-to-end encrypted sync and backup: the keys stay on the user's devices. The server stores and relays data it can't read: the mentor's memory, books, tasks, and the time bank shared across devices.
3. Hosted AI in a sealed enclave: [Tinfoil](https://tinfoil.sh/technology) runs open models on confidential GPUs, with open-source server code. The phone checks the enclave's hardware proof (attestation) before sending anything, then encrypts each request to a key only the enclave holds. Kemanda's server can relay requests and add the API key, but sees only encrypted data. Tinfoil doesn't keep the chats.
4. Server logic that needs readable data either moves to the phone, where most of Kemanda already runs, or runs in an enclave too (Tinfoil Containers). The phone checks that enclave's proof first, so it only talks to the public build.
5. Open source and builds anyone can reproduce, so anyone can check that the app and the server match the published code.

The other AI choices stay: a model on the phone, or the user's own key (that provider sees the data).

## What stays exposed

The same limits Signal has:

- Metadata: account email, payment details, IP addresses, and when and how much someone syncs or uses the AI. Keep as little as possible. When Signal gets a subpoena, all it can hand over is the signup date and last connection time.
- The app holds the keys, so a government could try to force a backdoored update, as the UK demanded of Apple in 2025. Open source and reproducible builds make that easier to catch.
- Losing all devices and the recovery key means losing the data.
- Enclaves hold up against admins and subpoenas, not against a state with physical access to the hardware. In 2025, researchers broke them by attaching a device to the server's memory.

## Questions

1. Tinfoil's models: which open models are there, are they good enough for the mentor and for grading quizzes in Portuguese and English, and what does a user cost per month compared with a regular AI API?
   - Reading book photos is answered in [book-photos](../book-photos/findings.md).
     - All four of Tinfoil's vision models read Portuguese and English pages almost perfectly.
     - A page costs $0.0004–0.001 and takes 2–5 s.
     - Tinfoil charges only tokens for images sent in chat requests.
2. Can Kemanda's server add its API key to a request while the content stays encrypted to the enclave? Is there an Android SDK that checks the attestation, or do we write that check ourselves?
   - Leads from the book-photos work, not yet checked: Tinfoil's docs list a [Kotlin SDK](https://docs.tinfoil.sh/sdk/kotlin-sdk.md) that verifies the enclave, and a guide to [proxying encrypted requests through your backend](https://docs.tinfoil.sh/guides/proxy-server.md).
3. Alternatives to Tinfoil, so we aren't tied to one company: other confidential AI providers, the open [OpenPcc](https://arxiv.org/html/2606.11145v1) design, or confidential GPU machines on Azure or Google Cloud.
4. Sync: an existing end-to-end encrypted sync library for Android, or encrypted snapshots and change logs of our own? How do two devices share one time bank, and settle conflicts, without the server reading it?
5. Recovery: a recovery key, a passkey, or a short PIN guarded by an enclave (as Signal does)? What does a non-technical user see?
6. Metadata: what is the least the server must keep for billing, abuse limits and AI usage, and can billing be kept apart from the data?

## How to research

Read Tinfoil's docs and open-source code, and try its API with real mentor and quiz-grading prompts. Read how Signal, 1Password and Proton handle sync and recovery.

## Done when

- A chosen design for sync, recovery and hosted AI, with a cost per user.
- A plain list of what the server can and can't see, ready for a privacy page.
