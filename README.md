# Storm Models 1.2.0

Кастомные модели игроков для Minecraft, синхронизируемые без аутентификации Mojang.

- Minecraft: 1.21.11, Fabric (Loader 0.18+)
- Java: 21
- Fabric API: 0.141.7+1.21.11
- Совместимость с CPM: через официальный API (CustomPlayerModels-API 1.21.11-0.6.27a)

## Сборка
`gradle build` — готовый jar в `build/libs/` (или через GitHub Actions: вкладка Actions -> Artifacts).

## Использование
Положите модель в `config/stormmodels`:
- `mymodel.cpmmodel` — для игроков с CPM (на сервере должен стоять CPM)
- `mymodel.bbmodel` / `mymodel.cpmproject` — для игроков со Storm Models
- `model.json` — простой формат

Мод должен стоять и на клиенте, и на сервере.
