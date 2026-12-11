/**
 * Stable public barrel for FlareIns views.
 *
 * The implementation is split by view responsibility while callers and the
 * plugin registration surface continue to import from this module.
 */
export {
  ACCOUNT_VIEW_TYPE,
  CHECKINS_VIEW_TYPE,
  FLARE_VIEW_TYPES,
  TASKS_VIEW_TYPE,
  openFlareView,
} from "./flareViewBase.js";
export { FlareTasksView } from "./tasksView.js";
export { FlareCheckinsView } from "./checkinsView.js";
export { FlareAccountView } from "./accountView.js";
