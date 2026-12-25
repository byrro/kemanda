# AI grading

## Why

Earned minutes are only worth something if the AI confirms real work and turns down fakes, at a cost people can afford.

## Decided

- Proof photos and videos come only from Kemanda's own camera, taken live. Picking from the gallery isn't allowed.

## Questions

Reading quizzes:

1. Do the questions come from the actual text, mixing specific details with "explain it in your own words"?
2. Is grading consistent? The same answer should get the same grade across runs, and across providers.
3. How often does an honest answer fail?
4. Can someone pass with a summary found online or written by another AI, without reading?

Task proof (dishes, cleaning a room, working out, cycling):

5. Does the AI reliably confirm real tasks?
6. A live camera still allows some cheats: photographing a screen or a printout, or showing the same clean room every time. Can the AI spot these? Do before-and-after photos help?
7. For video, how many frames are enough?
8. For rides and workouts, how much do GPS route and duration add?

Cost and choice of model:

9. Cost and wait time per quiz and per proof, by provider and model.
10. Are small, cheap models good enough? Are local models through Ollama?

## How to test

Build a small test set:

- Two or three book sections, each with good, weak and copied answers.
- Photo and video sets for a few tasks, real and faked.

Run it on several providers and models, and record accuracy, cost and wait time.

## Done when

- A default model for quizzes and one for task proof, each backed by accuracy and cost numbers.
- A list of the cheats that still get through, and whether each one matters.
