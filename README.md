# Durak Helper AI

Kotlin-based Durak rules and strategy engine for tables with **2 to 6 players**.

## Current scope

- 24-, 36-, and 52-card deck generation.
- Automatic deck selection based on player count.
- Exactly six starting cards per player.
- The physical trump card is dealt/drawn like any other card; its suit indicator remains visible after the card leaves the deck.
- Multiplayer turn, throw-in, and refill-order foundations.
- Automated unit tests through GitHub Actions.

## Automatic deck sizing

The engine selects the smallest supported deck that can deal six cards to every player. The trump indicator card is part of the normal deck and is not reserved as an extra card:

| Players | Selected deck |
|---:|---:|
| 2–4 | 24 cards |
| 5–6 | 36 cards |

An explicitly selected deck that is too small is rejected instead of silently giving players fewer than six cards.

## Screen recognition notes

- A green frame marks the player who is defending.
- A red frame marks the player who is attacking or throwing in cards.
- The trump suit symbol remains visible even when the physical trump card has been dealt.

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
