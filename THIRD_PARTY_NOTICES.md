# Third-party notices for Pony Chaos 1.0.14

This update introduces the following open-source components:

## Stockfish Multiplatform Lite 0.1.0

- Maven coordinate: `fr.axl-lvy:stockfish-multiplatform-lite:0.1.0`
- License: GNU General Public License, version 3 (GPL-3.0).
- Source code: https://github.com/Axl-Lvy/Stockfish-Multiplatform/tree/v0.1.0
- Upstream chess engine: Stockfish 18, https://github.com/official-stockfish/Stockfish
- The Lite artifact includes its small NNUE network and runs locally on Android; it does not download the engine or network during a chess game.
- The full GPL-3.0 license text is bundled at `app/src/main/assets/licenses/STOCKFISH-GPL-3.0.txt`.

## Chesslib 1.3.7

- Maven coordinate: `com.github.bhlangonijr:chesslib:1.3.7`
- License: Apache License 2.0.
- Source code: https://github.com/bhlangonijr/chesslib/tree/1.3.7
- The full Apache-2.0 license text is bundled at `app/src/main/assets/licenses/CHESSLIB-APACHE-2.0.txt`.

## Distribution note

Stockfish and the Stockfish Multiplatform Lite library are GPL-3.0 components. Distributing an APK that contains and links this engine requires compliance with the applicable GPL terms, including making the complete corresponding source code and build information available under compatible terms and preserving license and copyright notices. Review the license before publishing the APK. The project source and third-party source links above are provided to make that review possible.

Pony Chaos does not contact these services while the games are running. The chess engine is bundled locally by the Lite dependency.
