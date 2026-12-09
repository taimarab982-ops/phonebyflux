# Project instructions

- Target Minecraft 1.21.11 and Java 21. Keep Gradle Java and Kotlin toolchains compatible with Java 21.
- Use Official Mojang Mappings via `loom.officialMojangMappings()`. Do not introduce Yarn mappings or Yarn-named APIs.
- Keep common code in `src/main` and client-only code in `src/client`, matching Loom's split environment source sets. Common code must not depend on client-only classes or APIs.
- Keep common and client resources in their corresponding source sets, and register client-only entrypoints and mixins as client-only.
- Keep Fabric Data Generation integrated with the existing `fabricApi.configureDataGeneration` configuration and the `fabric-datagen` entrypoint. Use the `phonebyflux` mod ID; do not hand-maintain generated data that belongs in the data-generation pipeline.
- Preserve the mod ID `phonebyflux` consistently across Gradle configuration, Fabric metadata, resources, and generated data.
- Make focused changes that follow the existing Java/Kotlin and Gradle Kotlin DSL conventions. Avoid unrelated refactors and new dependencies unless required.
- Before finishing code changes, run the narrowest relevant check; use `./gradlew build` when validating a complete project change.
