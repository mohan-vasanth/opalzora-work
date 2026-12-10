/**
 * DEMO DATA — UI DEVELOPMENT ONLY.
 *
 * Loaded only when the app runs with `--mode demo` (npm run dev:demo / build:demo).
 * The production build never includes this file (see src/api/index.ts).
 * Every name in here is labelled "Demo" so it can never be mistaken for a real customer.
 * The camera here is a labelled browser-generated TEST PATTERN, not CCTV.
 */
import { ApiError } from '../api/errors';
import { newPasswordError, validUsername } from '../app/accountSetup';
import { isWithinViewingHours } from '../lib/time';
import type {
  Camera,
  CameraStatus,
  HomeSummary,
  Inspection,
  LiveViewApi,
  Photo,
  Project,
  ProjectListItem,
  Report,
  Stage,
  User,
} from '../api/types';

import imgPlinth from './images/plinth.jpg';
import imgFoundationPit from './images/foundation-pit.jpg';
import imgPcc from './images/pcc-flooring.jpg';
import imgEarth from './images/earth-compaction.jpg';
import imgBitumen from './images/bituminous-coating.jpg';
import imgPlinthPlaster from './images/plinth-plastering.jpg';
import imgPlinthMasonry from './images/plinth-masonry.jpg';
import imgBricks from './images/bricks-at-site.jpg';
import imgShuttering from './images/column-shuttering.jpg';
import imgConcrete from './images/concrete-pouring.jpg';
import imgColumnRebar from './images/column-reinforcement.jpg';
import imgFooting from './images/footing-inspection.jpg';
import imgBeamRebar from './images/beam-reinforcement.jpg';

export const DEMO_PASSWORD = 'Demo@1234';

const delay = <T,>(value: T, ms = 150) => new Promise<T>((r) => setTimeout(() => r(value), ms));
const clone = <T,>(v: T): T => structuredClone(v);

/** Calendar date `n` days before today, as YYYY-MM-DD (demo timeline only). */
function daysAgo(n: number): string {
  const d = new Date();
  d.setDate(d.getDate() - n);
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${y}-${m}-${day}`;
}

// ---------------------------------------------------------------- accounts
interface DemoAccount {
  user: User;
  password: string;
  projectIds: string[];
}

const accounts: DemoAccount[] = [
  {
    user: { id: 'demo-u1', fullName: 'Demo Customer', email: 'demo@opalzora.test', username: null, role: 'CUSTOMER', mustChangePassword: false, mustCompleteAccountSetup: false },
    password: DEMO_PASSWORD,
    projectIds: ['demo-p1'],
  },
  {
    user: { id: 'demo-u2', fullName: 'Demo Customer (two projects)', email: 'multi@opalzora.test', username: null, role: 'CUSTOMER', mustChangePassword: false, mustCompleteAccountSetup: false },
    password: DEMO_PASSWORD,
    projectIds: ['demo-p1', 'demo-p2'],
  },
  {
    user: { id: 'demo-u3', fullName: 'Demo New Customer', email: 'new@opalzora.test', username: null, role: 'CUSTOMER', mustChangePassword: true, mustCompleteAccountSetup: false },
    password: DEMO_PASSWORD,
    projectIds: [],
  },
  {
    user: { id: 'demo-u4', fullName: 'Demo Account Setup', email: 'setup@opalzora.test', username: null, role: 'CUSTOMER', mustChangePassword: true, mustCompleteAccountSetup: true },
    password: DEMO_PASSWORD,
    projectIds: [],
  },
];

const SESSION_KEY = 'opalzora-demo-session';
let currentId: string | null = (() => {
  try {
    return sessionStorage.getItem(SESSION_KEY);
  } catch {
    return null;
  }
})();

function setSession(id: string | null) {
  currentId = id;
  try {
    if (id) sessionStorage.setItem(SESSION_KEY, id);
    else sessionStorage.removeItem(SESSION_KEY);
  } catch {
    /* storage unavailable: session lasts until reload */
  }
}

function requireAccount(): DemoAccount {
  const acc = accounts.find((a) => a.user.id === currentId);
  if (!acc) throw new ApiError('UNAUTHENTICATED', 'Not signed in', 401);
  return acc;
}

function requireReadyAccount() {
  const acc = requireAccount();
  if (acc.user.mustChangePassword || acc.user.mustCompleteAccountSetup) {
    throw new ApiError('PASSWORD_CHANGE_REQUIRED', 'Complete account setup before continuing.', 403);
  }
  return acc;
}

function requireProject(projectId: string) {
  const acc = requireReadyAccount();
  // Same rule the backend enforces: a project you don't own simply doesn't exist for you.
  if (!acc.projectIds.includes(projectId)) throw new ApiError('NOT_FOUND', 'Not found', 404);
  const data = projects[projectId];
  if (!data) throw new ApiError('NOT_FOUND', 'Not found', 404);
  return data;
}

// ---------------------------------------------------------------- project data
interface DemoProject {
  project: Project;
  stages: Stage[];
  photos: Photo[];
  reports: Report[];
  inspections: Inspection[];
  cameras: (Camera & { state: CameraStatus['state'] })[];
}

const hours = { start: '09:00', end: '17:00', timezone: 'Asia/Kolkata' };

const stagesP1: Stage[] = [
  { id: 's1', name: 'Foundation', position: 1, status: 'COMPLETED', startedOn: daysAgo(40), completedOn: daysAgo(5) },
  { id: 's2', name: 'Plinth & floor base', position: 2, status: 'IN_PROGRESS', startedOn: daysAgo(4), completedOn: null },
  { id: 's3', name: 'Super structure', position: 3, status: 'UPCOMING', startedOn: null, completedOn: null },
  { id: 's4', name: 'RCC frame', position: 4, status: 'UPCOMING', startedOn: null, completedOn: null },
  { id: 's5', name: 'Plastering', position: 5, status: 'UPCOMING', startedOn: null, completedOn: null },
];
const stageName = (id: string) => stagesP1.find((s) => s.id === id)?.name ?? null;

let photoSeq = 0;
const photo = (d: number, url: string, caption: string, takenAt: string, stageId: string): Photo => ({
  id: `ph${++photoSeq}`,
  url,
  caption,
  photoDate: daysAgo(d),
  takenAt,
  stageId,
  stageName: stageName(stageId),
});

const report = (
  d: number,
  number: number,
  progressPercentage: number,
  workCompleted: string[],
  manpower: [string, number][],
  materials: [string, number, string][],
  siteProgressSummary: string,
  nextDayPlan: string[],
  remarks: string | null = null,
): Report => ({
  id: `r${number}`,
  reportDate: daysAgo(d),
  number,
  workCompleted,
  manpower: manpower.map(([role, headcount]) => ({ role, headcount })),
  materials: materials.map(([material, quantity, unit]) => ({ material, quantity, unit })),
  siteProgressSummary,
  progressPercentage,
  nextDayPlan,
  remarks,
  attachments: [],
});

const projects: Record<string, DemoProject> = {
  'demo-p1': {
    project: {
      id: 'demo-p1',
      projectName: 'Demo Residence',
      projectLocation: 'Tiruchirappalli (demo)',
      status: 'ACTIVE',
      customerName: 'Demo Customer',
      projectType: 'Residential · G+1',
      builtUpAreaSqft: 1850,
      startDate: daysAgo(45),
      expectedCompletionDate: daysAgo(-240),
      progressPercentage: 24,
      viewingHours: hours,
      timezone: hours.timezone,
    },
    stages: stagesP1,
    photos: [
      photo(0, imgPcc, 'PCC 1:4:8 flooring base', '10:40', 's2'),
      photo(0, imgEarth, 'Earth filling & consolidation', '12:15', 's2'),
      photo(0, imgPlinth, 'Plinth level overview', '15:30', 's2'),
      photo(1, imgBitumen, 'Bituminous coating', '11:05', 's2'),
      photo(1, imgPlinthPlaster, 'Plinth plastering', '14:20', 's2'),
      photo(2, imgPlinthMasonry, 'Plinth masonry in CM 1:5', '10:15', 's2'),
      photo(2, imgBricks, 'Bricks received at site', '12:40', 's2'),
      photo(3, imgShuttering, 'Column work up to plinth', '15:05', 's1'),
      photo(4, imgConcrete, 'Column concreting', '11:30', 's1'),
      photo(4, imgColumnRebar, 'Column reinforcement', '09:40', 's1'),
      photo(4, imgFooting, 'Footing check', '16:00', 's1'),
    ],
    reports: [
      report(0, 24, 24,
        ['PCC 1:4:8 laid as flooring base in living and kitchen areas', 'Earth filling consolidated in bedroom areas', 'Curing of plinth masonry continued'],
        [['Masons', 3], ['Helpers', 6], ['Site supervisor', 1]],
        [['UltraTech cement', 30, 'bags'], ['20 mm jelly', 1, 'unit'], ['M-sand', 1, 'unit']],
        'PCC flooring base about 60% complete. Earth filling finished in all rooms.',
        ['Complete PCC flooring base in remaining rooms', 'Curing of PCC', 'Marking of super structure walls']),
      report(1, 23, 22,
        ['Bituminous coating applied at plinth level', 'Plinth plastering completed on outer face', 'Earth filling, first two layers consolidated'],
        [['Masons', 2], ['Helpers', 7], ['Site supervisor', 1]],
        [['Earthen soil', 4, 'loads'], ['Bituminous coating', 2, 'drums']],
        'Waterproofing at plinth level complete. Earth filling in progress.',
        ['Complete earth filling and consolidation', 'Start PCC 1:4:8 flooring base']),
      report(2, 22, 20,
        ['Plinth masonry with fly ash bricks in CM 1:5 completed', 'Plinth height checked: 3 ft from existing earth level'],
        [['Masons', 4], ['Helpers', 6], ['Site supervisor', 1]],
        [['Fly ash bricks', 1500, 'nos'], ['UltraTech cement', 25, 'bags'], ['M-sand', 1, 'unit']],
        'Plinth masonry complete on all sides. Masonry inspection done.',
        ['Plinth plastering', 'Bituminous coating at plinth level'],
        'Masonry inspection completed by the site engineer.'),
      report(3, 21, 18,
        ['Plinth masonry started along the outer walls', 'Column concrete up to plinth level cured'],
        [['Masons', 4], ['Helpers', 5], ['Site supervisor', 1]],
        [['Fly ash bricks', 2500, 'nos'], ['UltraTech cement', 20, 'bags']],
        'Plinth masonry about 40% complete.',
        ['Continue plinth masonry on inner walls']),
      report(4, 20, 16,
        ['Column concrete (M20) poured up to plinth level', 'Curing of footings continued'],
        [['Masons', 2], ['Helpers', 6], ['Bar benders', 2], ['Site supervisor', 1]],
        [['UltraTech cement', 35, 'bags'], ['20 mm & 12 mm jelly', 2, 'units'], ['ARS 550D CRS TMT', 0.4, 'MT']],
        'Foundation stage complete. Plinth stage begins.',
        ['Start plinth masonry with fly ash bricks']),
    ],
    inspections: [
      {
        id: 'i1', stage: 'FOUNDATION', status: 'COMPLETED', inspectionDate: daysAgo(12), inspectedBy: 'Site engineer',
        remarks: 'Footings ready for reinforcement.',
        checklist: [
          { id: 'c1', item: 'Excavation depth and footing size as per structural drawing', isCompleted: true, remarks: null },
          { id: 'c2', item: 'PCC bed level checked', isCompleted: true, remarks: null },
          { id: 'c3', item: 'Footing positions verified against drawing', isCompleted: true, remarks: null },
        ],
        photos: [{ id: 'ip1', url: imgFoundationPit, caption: 'Footing excavation' }, { id: 'ip2', url: imgFooting, caption: 'Footing check' }],
      },
      {
        id: 'i2', stage: 'REINFORCEMENT', status: 'COMPLETED', inspectionDate: daysAgo(9), inspectedBy: 'Site engineer',
        remarks: 'Cleared for concreting.',
        checklist: [
          { id: 'c4', item: 'ARS 550D CRS TMT bar sizes as per drawing', isCompleted: true, remarks: null },
          { id: 'c5', item: 'Bar spacing and cover blocks checked', isCompleted: true, remarks: null },
          { id: 'c6', item: 'Column alignment checked', isCompleted: true, remarks: null },
        ],
        photos: [{ id: 'ip3', url: imgColumnRebar, caption: 'Column reinforcement' }, { id: 'ip4', url: imgBeamRebar, caption: 'Reinforcement check' }],
      },
      {
        id: 'i3', stage: 'CONCRETE_WORK', status: 'COMPLETED', inspectionDate: daysAgo(6), inspectedBy: 'Site engineer',
        remarks: 'Concrete work accepted. Curing in progress.',
        checklist: [
          { id: 'c7', item: 'M20 mix as specified', isCompleted: true, remarks: null },
          { id: 'c8', item: 'Compaction during pouring checked', isCompleted: true, remarks: null },
          { id: 'c9', item: 'Curing started on time', isCompleted: true, remarks: null },
        ],
        photos: [{ id: 'ip5', url: imgConcrete, caption: 'Concrete pouring' }, { id: 'ip6', url: imgShuttering, caption: 'Column concrete' }],
      },
      {
        id: 'i4', stage: 'MASONRY', status: 'IN_PROGRESS', inspectionDate: daysAgo(2), inspectedBy: 'Site engineer',
        remarks: 'Plinth masonry accepted. Super structure masonry will be inspected at that stage.',
        checklist: [
          { id: 'c10', item: 'Fly ash bricks in CM 1:5 for plinth', isCompleted: true, remarks: null },
          { id: 'c11', item: 'Plinth height 3 ft from existing earth level', isCompleted: true, remarks: null },
          { id: 'c12', item: 'Super structure walls: line, level and plumb', isCompleted: false, remarks: null },
        ],
        photos: [{ id: 'ip7', url: imgPlinthMasonry, caption: 'Plinth masonry' }, { id: 'ip8', url: imgBricks, caption: 'Bricks at site' }],
      },
      { id: 'i5', stage: 'PLUMBING', status: 'UPCOMING', inspectionDate: null, inspectedBy: null, remarks: null, checklist: [], photos: [] },
      { id: 'i6', stage: 'ELECTRICAL', status: 'UPCOMING', inspectionDate: null, inspectedBy: null, remarks: null, checklist: [], photos: [] },
    ],
    cameras: [
      { id: 'cam1', cameraIdentifier: 'CAM 01', cameraName: 'Test pattern', position: 1, isTestSource: true, state: 'READY' },
      { id: 'cam2', cameraIdentifier: 'CAM 02', cameraName: 'Not connected', position: 2, isTestSource: false, state: 'OFFLINE' },
    ],
  },
  // Second project exists only to exercise the project switcher; it has no updates yet (empty states).
  'demo-p2': {
    project: {
      id: 'demo-p2',
      projectName: 'Demo Villa (new)',
      projectLocation: 'Srirangam (demo)',
      status: 'PLANNED',
      customerName: 'Demo Customer (two projects)',
      projectType: null,
      builtUpAreaSqft: null,
      startDate: null,
      expectedCompletionDate: null,
      progressPercentage: 0,
      viewingHours: hours,
      timezone: hours.timezone,
    },
    stages: [],
    photos: [],
    reports: [],
    inspections: [],
    cameras: [],
  },
};

const CONTACT = { phone: '93630 55707', address: '2nd floor, KN Nest, Lalgudi Road, No.1 Tollgate, Tiruchirappalli 621216' };

// ---------------------------------------------------------------- API
export const demoApi: LiveViewApi = {
  isDemo: true,

  async me() {
    const acc = accounts.find((a) => a.user.id === currentId);
    return delay(acc ? clone(acc.user) : null, 80);
  },

  async login(identifier, password) {
    await delay(null, 250);
    const normalized = identifier.trim().toLowerCase();
    const acc = accounts.find((a) => (a.user.username ?? a.user.email) === normalized);
    if (!acc || acc.password !== password) throw new ApiError('INVALID_CREDENTIALS', 'Invalid credentials', 401);
    setSession(acc.user.id);
    return clone(acc.user);
  },

  async logout() {
    setSession(null);
    return delay(undefined, 80);
  },

  async changePassword(currentPassword, newPassword) {
    const acc = requireAccount();
    if (acc.user.mustCompleteAccountSetup) {
      throw new ApiError('PASSWORD_CHANGE_REQUIRED', 'Complete account setup before continuing.', 403);
    }
    await delay(null, 250);
    if (acc.password !== currentPassword) {
      throw new ApiError('VALIDATION_FAILED', 'Current password is incorrect.', 400, { currentPassword: 'Current password is incorrect.' });
    }
    acc.password = newPassword;
    acc.user.mustChangePassword = false;
    return clone(acc.user);
  },

  async completeAccountSetup(username, newPassword, confirmNewPassword) {
    const acc = requireAccount();
    if (!acc.user.mustCompleteAccountSetup) {
      throw new ApiError('FORBIDDEN', 'Account setup is unavailable.', 403);
    }
    const normalized = username.trim().toLowerCase();
    const fields: Record<string, string> = {};
    if (!validUsername(normalized)) fields.username = 'Enter a valid username.';
    const passwordError = newPasswordError(newPassword);
    if (passwordError) fields.newPassword = passwordError;
    else if (newPassword === acc.password) fields.newPassword = 'Choose a password different from your temporary password.';
    if (newPassword !== confirmNewPassword) fields.confirmNewPassword = 'The new passwords must match.';
    if (Object.keys(fields).length) throw new ApiError('VALIDATION_FAILED', 'Check the account setup details.', 400, fields);
    if (accounts.some((account) => account.user.username === normalized)) {
      throw new ApiError('CONFLICT', 'Choose a different username.', 409, { username: 'This username is already in use.' });
    }
    acc.password = newPassword;
    acc.user.username = normalized;
    acc.user.mustChangePassword = false;
    acc.user.mustCompleteAccountSetup = false;
    return clone(acc.user);
  },

  async listProjects() {
    const acc = requireReadyAccount();
    const list: ProjectListItem[] = acc.projectIds.map((id) => {
      const { project } = projects[id];
      return {
        id: project.id,
        projectName: project.projectName,
        projectLocation: project.projectLocation,
        status: project.status,
        timezone: project.viewingHours.timezone,
      };
    });
    return delay(list);
  },

  async getSummary(projectId) {
    const d = requireProject(projectId);
    const latestPhotoDate = d.photos.map((p) => p.photoDate).sort().at(-1);
    const dayPhotos = latestPhotoDate ? d.photos.filter((p) => p.photoDate === latestPhotoDate) : [];
    const latestReport = [...d.reports].sort((a, b) => b.reportDate.localeCompare(a.reportDate))[0];
    const latestInsp = d.inspections
      .filter((i) => i.inspectionDate)
      .sort((a, b) => (b.inspectionDate ?? '').localeCompare(a.inspectionDate ?? ''))[0];
    const preview = [...d.photos].sort((a, b) => b.photoDate.localeCompare(a.photoDate))[0];
    const firstCam = d.cameras[0];
    const summary: HomeSummary = {
      project: d.project,
      stages: d.stages,
      contact: CONTACT,
      cameraCount: d.cameras.length,
      cameraStatus: firstCam
        ? {
            cameraId: firstCam.id,
            state: firstCam.state,
            withinViewingHours: isWithinViewingHours(d.project.viewingHours, new Date()),
            viewingHours: d.project.viewingHours,
            checkedAt: new Date().toISOString(),
          }
        : null,
      latestPhotoDay: latestPhotoDate ? { date: latestPhotoDate, count: dayPhotos.length, firstCaption: dayPhotos[0].caption } : null,
      latestReport: latestReport ? { date: latestReport.reportDate, number: latestReport.number, progressPercentage: latestReport.progressPercentage } : null,
      latestInspection: latestInsp ? { stage: latestInsp.stage, date: latestInsp.inspectionDate! } : null,
      previewPhoto: preview ? { url: preview.url, date: preview.photoDate } : null,
    };
    return delay(clone(summary));
  },

  async getStages(projectId) {
    return delay(clone(requireProject(projectId).stages));
  },

  async listPhotoDates(projectId) {
    const dates = [...new Set(requireProject(projectId).photos.map((p) => p.photoDate))].sort().reverse();
    return delay(dates);
  },

  async listPhotos(projectId, q) {
    const list = requireProject(projectId).photos.filter(
      (p) => (!q.date || p.photoDate === q.date) && (!q.stageId || p.stageId === q.stageId),
    );
    return delay(clone(list));
  },

  async listReports(projectId) {
    const list = requireProject(projectId)
      .reports.map(({ id, reportDate, number }) => ({ id, reportDate, number }))
      .sort((a, b) => b.reportDate.localeCompare(a.reportDate));
    return delay(list);
  },

  async getReport(projectId, date) {
    const r = requireProject(projectId).reports.find((x) => x.reportDate === date);
    if (!r) throw new ApiError('NOT_FOUND', 'No report for this date', 404);
    return delay(clone(r));
  },

  async listInspections(projectId) {
    return delay(clone(requireProject(projectId).inspections));
  },

  async listCameras(projectId) {
    const cams: Camera[] = requireProject(projectId).cameras.map((c) => ({
      id: c.id,
      cameraIdentifier: c.cameraIdentifier,
      cameraName: c.cameraName,
      position: c.position,
      isTestSource: c.isTestSource,
    }));
    return delay(cams);
  },

  async getCameraStatus(projectId, cameraId) {
    const d = requireProject(projectId);
    const cam = d.cameras.find((c) => c.id === cameraId);
    if (!cam) throw new ApiError('NOT_FOUND', 'Not found', 404);
    const status: CameraStatus = {
      cameraId,
      state: cam.state,
      withinViewingHours: isWithinViewingHours(d.project.viewingHours, new Date()),
      viewingHours: d.project.viewingHours,
      checkedAt: new Date().toISOString(),
    };
    return delay(status);
  },

  async createStreamSession(projectId, cameraId) {
    const d = requireProject(projectId);
    const cam = d.cameras.find((c) => c.id === cameraId);
    if (!cam) throw new ApiError('NOT_FOUND', 'Not found', 404);
    // Mirrors the backend rule: no stream outside the agreed hours.
    if (!isWithinViewingHours(d.project.viewingHours, new Date())) {
      throw new ApiError('OUTSIDE_VIEWING_HOURS', 'Outside viewing hours', 403);
    }
    if (cam.state !== 'READY' || !cam.isTestSource) throw new ApiError('CAMERA_UNAVAILABLE', 'Camera offline', 503);
    return delay({ kind: 'test-pattern' as const, isTestSource: true as const, expiresAt: new Date(Date.now() + 5 * 60_000).toISOString() });
  },

  async endStreamSession() {
    return delay(undefined);
  },

  async reportStreamEvent() {
    return delay(undefined);
  },
};
