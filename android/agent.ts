import { removeProject, selectProject } from "../shared/project-index.cjs";

const { FLECTEN_PROFILE: profile, FLECTEN_CWD: cwd, FLECTEN_REMOVE: remove } = process.env;
if (!cwd || !profile) throw new Error("Missing Android workspace");
if (remove) removeProject(profile, remove);
selectProject(profile, process.env.FLECTEN_PROJECTLESS === "1" ? null : cwd);
process.chdir(cwd);
await import("../src/app/server");
