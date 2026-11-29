// The words of the save questions (docs/SAVES.md), the same on the website and in the Android launcher
// (android/app/.../SaveWords.kt; SaveWordsTest keeps them equal). {name}, {device}, {time} and {reason} are filled in by
// `words`. The website's own cases (another tab of this browser) stay in web/saves-ui.mjs.
export const SAVE_WORDS = {
  lockTitle: 'In use on {device}',
  lockLine: 'In use on {device} · last seen {time}',
  overrideWarning: 'Overriding discards any progress and unlocks on {device} that have not synced.',
  override: 'Override lock',
  conflictTitle: '{name} changed in two places',
  conflictText: 'Your account has a newer version, and this device has progress that never synced.',
  conflictChoices: "The cloud copy discards this device's progress and unlocks. This device's copy replaces the account's version, which stays a recovery snapshot.",
  useCloud: 'Use the cloud copy',
  keepMine: "Keep this device's copy",
  overriddenTitle: 'Save taken over',
  overridden: 'This save was taken over on {device}. Progress and unlocks since your last sync were discarded.',
  overriddenAt: 'This save was taken over on {device} at {time}. Progress and unlocks since your last sync were discarded.',
  deletedTitle: '{name} was deleted on another device',
  deletedText: 'This device has progress of it that never synced.',
  deleteHereToo: 'Delete here too',
  uploadAgain: 'Upload again',
  deletedRemoved: '{name} was deleted on another device.',
  deleteTitle: 'Delete {name}?',
  deleteCloud: 'Deleted on this device and in your account, with its recovery snapshots. This cannot be undone.',
  deleteLocal: 'This cannot be undone.',
  deleteLockedWarning: 'That game may have progress and unlocks that have not synced yet. Deleting discards them.',
  deleteAnyway: 'Delete anyway',
  deleteOffline: 'Connect to delete this save from your account.',
  snapshotsText: 'The last 10 versions in your account.',
  restoreTitle: 'Restore the save from {time}?',
  restoreText: 'The newer versions stay as snapshots, so this can be undone.',
  restoreUnsynced: 'Progress on this device that has not synced yet is discarded.',
  restoreHeld: 'This save is in use on {device}.',
  restored: 'Restored {name} from {time}.',
  notSynced: 'Not synced: {reason}',
  keepOffline: "Connect to keep this device's copy of {name}: the account has a newer version.",
  savesFull: 'An account has at most {count} saves. Delete one first.',
};

/** One of SAVE_WORDS with its {fields} filled in. */
export const words = (key, fields = {}) => SAVE_WORDS[key].replace(/\{(\w+)\}/g, (m, f) => f in fields ? String(fields[f]) : m);
