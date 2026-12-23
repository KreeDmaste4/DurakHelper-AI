# Durak Helper AI

Kotlin-based Durak rules and strategy engine for tables with **2 to 6 players**. The first milestone builds a testable game core independently from the Android interface.

## Current scope

- Standard four-suit card model.
- 24-, 36-, and 52-card deck generation.
- Configurable table size from two to six players.
- Basic attack/defense card comparison with trump rules.
- Multiplayer turn, throw-in, and refill-order foundations.
- Automated unit tests and GitHub Actions test workflow.

## Planned milestones

1. Complete game-state model and legal move generation.
2. Podkidnoy and perevodnoy rules for 2-6 players.
3. Correct draw order: attacker first, clockwise seats next, defender last; refill hands up to six while cards remain.
4. Hidden-card tracking and probability-based opponent-hand sampling for multiple opponents.
5. Search-based strategy engine and explainable recommendations.
6. Android screen-capture/OCR integration and APK workflow.

Unknown opponent cards will be represented as unknowns or probabilities, never as certain facts. A player must not be declared the winner while the draw pile can still refill hands.

## Build

Requires JDK 17 and Gradle 8.10.2 or compatible. Run tests with `gradle test`.
