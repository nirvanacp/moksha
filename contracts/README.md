# Contracts

These files define the messages that the SDKs, the browser code and the runtime exchange. The definitions live in one place so that Rust, TypeScript, Kotlin and Dart agree.

| Folder | What it holds |
| --- | --- |
| `schema/` | The source of the runtime messages. Edit this one. |
| `generated/` | Kotlin and Dart types, a JSON Schema, sample messages and an operation list. |
| `rust/` | The `moksha-contracts` crate, with generated and handwritten types. |
| `typescript/` | The `@moksha/contracts` package, with generated and handwritten types. |
| `test/` | Tests that hold the languages to the same rules, with their shared cases. |

## Change a message

1. Edit `schema/runtime.mjs`.
2. Run `npm run generate`. It writes the files in `generated/` and the generated files in the Rust, TypeScript and Flutter packages.
3. Run `npm run check:contracts`. It fails if a generated file is out of date, then runs the TypeScript and Rust tests.

Do not edit a generated file by hand. The manifest and bundle rules are handwritten in both Rust and TypeScript, so change both and compare them. Only a maintainer changes the contract version.
