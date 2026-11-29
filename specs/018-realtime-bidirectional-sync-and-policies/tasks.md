# Tasks: 018-realtime-bidirectional-sync-and-policies

- [x] T001 Audit all Desktop <-> Mobile sync gaps and policy fields
- [x] T002 Create Spec 018 plan (`spec.md`, `plan.md`, `tasks.md`)
- [x] T003 Apply Supabase migration `20261128010000_realtime_sync_cursor.sql` (`offices.sync_version`, statement triggers, `get_office_sync_version()`)
- [x] T004 Upgrade Mobile sync (`types.ts`, `supabase-client.ts`, `local-store.ts`, `cloud-sync.ts`) for full LWW policy sync, collector protection, and 4s foreground cursor watcher
- [x] T005 Enforce all collector policies live in Mobile UI (`App.tsx`, `TodayCollectionsView.tsx`, `NewLoanModal.tsx`) and add regression tests (`cloud-sync-safety.test.ts`)
- [x] T006 Upgrade Desktop (`SupabaseRegistryClient.java`, `DesktopCloudSyncService.java`, `CarteraApplication.java`, `ConfigurationView.java`, `AppVersion.java` `1.2.7`) for 400ms immediate push, 4s cursor polling, full company/policy sync, and JUnit tests
- [x] T007 Run Mobile (`typecheck` + `test:finance`) and Desktop (`compileJava` + JUnit + `buildOtaPatch v1.2.7`)
- [x] T008 Commit, push to `main`, and deploy Web (`1.2.35`), Android OTA (`preview`), and Desktop OTA (`v1.2.7`)
