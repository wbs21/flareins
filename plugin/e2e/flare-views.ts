import assert from "node:assert/strict";
import {
  formatAmount,
  newAccountId,
  parseAccount,
  parseCheckin,
  checkinBestStreak,
  checkinStreak,
  parseTasks,
  renderAccount,
  renderCheckin,
  renderTask,
  deleteTask,
  toggleTaskStatus,
  updateTask,
  updateTaskTitle,
  withCheckinToday,
} from "../src/flareData.js";

const taskText = [
  "* TODO Buy milk :home:",
  "DEADLINE: <2026-12-12 Sat>",
  "* DONE Ship release",
  "CLOSED: [2026-12-10 Thu]",
  "* Plain note",
  "",
].join("\n");

const tasks = parseTasks("FlareIns/tasks/inbox.org", taskText);
assert.equal(tasks.length, 2);
assert.equal(tasks[0].title, "Buy milk");
assert.equal(tasks[0].keyword, "TODO");
assert.equal(tasks[0].deadline, "2026-12-12");
assert.equal(tasks[0].tags[0], "home");
assert.equal(tasks[1].done, true);

const toggled = toggleTaskStatus(taskText, 0, "2026-12-11");
assert.match(toggled, /^\* DONE Buy milk/m);
assert.match(toggled, /CLOSED: \[2026-12-11]/);
const reopened = toggleTaskStatus(toggled, 0, "2026-12-11");
assert.match(reopened, /^\* TODO Buy milk/m);
assert.doesNotMatch(reopened.split("\n")[1], /CLOSED/);
const renamed = updateTaskTitle(taskText, 0, "Buy oat milk");
assert.match(renamed, /^\* TODO Buy oat milk :home:/m);
const withoutTask = deleteTask(taskText, 0);
assert.doesNotMatch(withoutTask, /Buy milk/);
assert.match(withoutTask, /Ship release/);

const draft = {
  title: "New task",
  priority: "A",
  scheduled: "2026-12-12",
  deadline: "2026-12-15",
  tags: ["home", "errand"],
};
const created = renderTask(draft, "task-9");
assert.match(created, /^\* TODO \[#A\] New task :home:errand:/m);
assert.match(created, /SCHEDULED: <2026-12-12>/);
const edited = updateTask(created, 0, { ...draft, title: "Renamed", deadline: "2026-12-20" });
assert.match(edited, /^\* TODO \[#A\] Renamed :home:errand:/m);
assert.match(edited, /DEADLINE: <2026-12-20>/);

const checkinText = [
  "#+TITLE: Reading",
  "#+DESCRIPTION: 30 minutes",
  "#+ORDER: 2",
  "#+ARCHIVED: false",
  "",
  "* 2026-12",
  "- [2026-12-08]",
  "- [2026-12-08]",
  "",
].join("\n");
const checkin = parseCheckin("FlareIns/checkins/reading.org", checkinText);
assert.equal(checkin.title, "Reading");
assert.equal(checkin.total, 2);
const checked = withCheckinToday(checkinText, "2026-12-11");
assert.equal(parseCheckin("reading.org", checked).total, 3);
assert.equal(withCheckinToday(checked, "2026-12-11"), checked);
assert.equal(checkinStreak(["2026-12-11", "2026-12-10", "2026-12-09"], "2026-12-11"), 3);
assert.equal(checkinBestStreak(["2026-12-01", "2026-12-02", "2026-12-05", "2026-12-06", "2026-12-07"]), 3);

const renderedCheckin = renderCheckin({
  title: "Exercise",
  description: "",
  order: 0,
  archived: false,
  dates: ["2026-12-11"],
});
assert.equal(parseCheckin("exercise.org", renderedCheckin).total, 1);

const accountText = [
  "#+TITLE: Account",
  "#+TYPE: flareins-account",
  "#+VERSION: 1",
  "",
  "* 2026-12",
  "** [a1b2c3d4] 2026-12-08 :早餐:",
  ":PROPERTIES:",
  ":AMOUNT: 12.50",
  ":NOTE: 豆浆油条",
  ":END:",
  "",
].join("\n");
const records = parseAccount(accountText);
assert.equal(records.length, 1);
assert.equal(records[0].amountCents, 1250);
assert.equal(records[0].category, "早餐");
assert.equal(records[0].note, "豆浆油条");
const id = newAccountId(records);
assert.match(id, /^[a-z0-9]{8}$/);
assert.notEqual(id, "a1b2c3d4");

const renderedAccount = renderAccount([
  ...records,
  { id, date: "2026-12-09", amountCents: 800, category: "交通", note: "" },
]);
assert.match(renderedAccount, /2026-12-09 :交通:/);
assert.equal(parseAccount(renderedAccount).length, 2);
assert.equal(formatAmount(800), "8.00");

console.log("flare views data: OK");
