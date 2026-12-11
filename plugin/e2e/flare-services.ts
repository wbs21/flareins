import assert from "node:assert/strict";
import type { App } from "obsidian";
import { AccountService, CheckinService, TaskService } from "../src/flareServices.js";
import { ACCOUNT_FILE, CHECKINS_DIR, TASKS_DIR, parseAccount, parseCheckin, parseTasks } from "../src/flareData.js";

class FakeVault {
  readonly files = new Map<string, string>();

  adapter = {
    list: async (directory: string) => ({
      files: [...this.files.keys()].filter((path) => path.startsWith(`${directory}/`)),
      folders: [],
    }),
    read: async (path: string) => {
      const text = this.files.get(path);
      if (text === undefined) throw new Error(`missing ${path}`);
      return text;
    },
    write: async (path: string, text: string) => {
      this.files.set(path, text);
    },
    mkdir: async () => undefined,
    remove: async (path: string) => {
      if (!this.files.delete(path)) throw new Error(`missing ${path}`);
    },
  };

  getAbstractFileByPath(path: string) {
    return this.files.has(path) ? { path } : null;
  }
}

const vault = new FakeVault();
const app = { vault } as unknown as App;

const tasks = new TaskService(app);
await tasks.add({ title: "Buy milk", tags: ["home"] });
let list = parseTasks(`${TASKS_DIR}/inbox.org`, vault.files.get(`${TASKS_DIR}/inbox.org`) ?? "");
assert.equal(list.length, 1);
assert.equal(list[0].title, "Buy milk");
await tasks.toggle(list[0]);
list = await tasks.list();
assert.equal(list[0].done, true);
await tasks.update(list[0], { title: "Buy oat milk", tags: ["home"] });
assert.match(vault.files.get(`${TASKS_DIR}/inbox.org`) ?? "", /Buy oat milk/);
await tasks.remove((await tasks.list())[0]);
assert.equal(parseTasks(`${TASKS_DIR}/inbox.org`, vault.files.get(`${TASKS_DIR}/inbox.org`) ?? "").length, 0);

const checkins = new CheckinService(app);
await checkins.add("Reading", "30 minutes");
let projects = await checkins.list();
assert.equal(projects.length, 1);
assert.equal(projects[0].title, "Reading");
await checkins.checkIn(projects[0]);
projects = await checkins.list();
assert.equal(projects[0].total, 1);
await checkins.update(projects[0], "Reading", "20 minutes");
assert.equal(parseCheckin(projects[0].file, vault.files.get(projects[0].file) ?? "").description, "20 minutes");
await checkins.remove((await checkins.list())[0]);
assert.equal((await checkins.list()).length, 0);
assert.equal([...vault.files.keys()].filter((path) => path.startsWith(`${CHECKINS_DIR}/`)).length, 0);

const accounts = new AccountService(app);
await accounts.add({ date: "2026-12-11", amount: 12.5, category: " Food ", note: "lunch" });
let records = parseAccount(vault.files.get(ACCOUNT_FILE) ?? "");
assert.equal(records.length, 1);
assert.equal(records[0].amountCents, 1250);
assert.equal(records[0].category, "Food");
await accounts.update(records[0], { date: "2026-12-12", amount: 13, category: "food", note: "dinner" });
records = await accounts.list();
assert.equal(records[0].date, "2026-12-12");
assert.equal(records[0].amountCents, 1300);
await accounts.remove(records[0]);
assert.equal((await accounts.list()).length, 0);

console.log("flare services: OK");
