# Durak Helper AI

Kotlin-based Durak rules and strategy engine for tables with **2 to 6 players**.

## Current scope

- 24-, 36-, and 52-card deck generation.
- Automatic deck selection based on player count.
- Exactly six starting cards per player, with one visible trump card reserved.
- Rejects configurations where the selected deck cannot deal all hands.
- Multiplayer turn, throw-in, and refill-order foundations.
- Automated unit tests through GitHub Actions.

## Automatic deck sizing

The engine selects the smallest supported deck that can deal six cards to every player and reserve one face-up trump card:

| Players | Selected deck |
|---:|---:|
| 2–3 | 24 cards |
| 4–5 | 36 cards |
| 6 | 52 cards |

An explicitly selected deck that is too small is rejected instead of silently giving players fewer than six cards.

## Planned milestones

1. Complete legal move generation and full round transitions.
2. Podkidnoy and perevodnoy rules for 2–6 players.
3. Correct refill order: attacker first, clockwise seats next, defender last.
4. Hidden-card tracking and probability-based opponent-hand sampling.
5. Search-based strategy engine with explainable recommendations.
6. Android screen-capture/OCR integration and APK workflow.

Unknown opponent cards will be represented as unknowns or probabilities, never as certain facts. A player must not be declared the winner while the draw pile can still refill hands.

## Build

Requires JDK 17. Run tests with `gradle test`.
