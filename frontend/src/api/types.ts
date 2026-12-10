/**
 * API contract shared by the real HTTP client and the demo fixture.
 * Field names follow the Phase 1 schema (docs/phase-1-rca-and-plan.md §5, §7.2).
 * Dates are ISO strings: `YYYY-MM-DD` for calendar dates, `HH:mm` for times.
 */

export type Role = 'ADMIN' | 'CUSTOMER';
export type ProgressStatus = 'UPCOMING' | 'IN_PROGRESS' | 'COMPLETED';
export type ProjectStatus = 'PLANNED' | 'ACTIVE' | 'ON_HOLD' | 'COMPLETED';
export type InspectionStage =
  | 'FOUNDATION'
  | 'REINFORCEMENT'
  | 'CONCRETE_WORK'
  | 'MASONRY'
  | 'PLUMBING'
  | 'ELECTRICAL';

export interface User {
  id: string;
  fullName: string;
  email: string;
  username: string | null;
  role: Role;
  mustChangePassword: boolean;
  mustCompleteAccountSetup: boolean;
}

export interface ProjectListItem {
  id: string;
  projectName: string;
  projectLocation: string;
  status: ProjectStatus;
  /** IANA time zone of the site, used for "Today" labels and the camera clock. */
  timezone: string;
}

export interface ViewingHours {
  start: string; // HH:mm
  end: string; // HH:mm
  timezone: string; // IANA, e.g. Asia/Kolkata
}

export interface Project extends ProjectListItem {
  customerName: string;
  projectType: string | null;
  builtUpAreaSqft: number | null;
  startDate: string | null;
  expectedCompletionDate: string | null;
  progressPercentage: number;
  viewingHours: ViewingHours;
}

export interface Stage {
  id: string;
  name: string;
  position: number;
  status: ProgressStatus;
  startedOn: string | null;
  completedOn: string | null;
}

export interface ContactInfo {
  phone: string;
  address: string;
}

export interface HomeSummary {
  project: Project;
  stages: Stage[];
  contact: ContactInfo;
  cameraCount: number;
  /** Status of the first active camera (null when the project has no camera). */
  cameraStatus: CameraStatus | null;
  latestPhotoDay: { date: string; count: number; firstCaption: string } | null;
  latestReport: { date: string; number: number; progressPercentage: number } | null;
  latestInspection: { stage: InspectionStage; date: string } | null;
  /** Most recent site photo, used only as a labelled still on the Home camera card. */
  previewPhoto: { url: string; date: string } | null;
}

export interface Photo {
  id: string;
  url: string; // short-lived signed URL
  caption: string;
  photoDate: string;
  takenAt: string | null;
  stageId: string | null;
  stageName: string | null;
}

export interface PhotoQuery {
  date?: string;
  stageId?: string;
}

export interface ReportListItem {
  id: string;
  reportDate: string;
  number: number;
}

export interface Report extends ReportListItem {
  workCompleted: string[];
  manpower: { role: string; headcount: number }[];
  materials: { material: string; quantity: number; unit: string }[];
  siteProgressSummary: string | null;
  progressPercentage: number;
  nextDayPlan: string[];
  remarks: string | null;
  attachments: { id: string; fileName: string; url: string }[];
}

export interface Inspection {
  id: string;
  stage: InspectionStage;
  status: ProgressStatus;
  inspectionDate: string | null;
  inspectedBy: string | null;
  remarks: string | null;
  checklist: { id: string; item: string; isCompleted: boolean; remarks: string | null }[];
  photos: { id: string; url: string; caption: string | null }[];
}

export interface Camera {
  id: string;
  cameraIdentifier: string; // e.g. "CAM 01"
  cameraName: string;
  position: number;
  isTestSource: boolean;
}

export type CameraState = 'READY' | 'OFFLINE' | 'NOT_CONFIGURED' | 'ERROR';

export interface CameraStatus {
  cameraId: string;
  state: CameraState;
  withinViewingHours: boolean;
  viewingHours: ViewingHours;
  checkedAt: string; // ISO timestamp
}

export interface IceServer {
  urls: string[];
  username?: string;
  credential?: string;
}

/**
 * A live-view session the backend authorised right now. The token starts the media session once (it is short-lived, and
 * only ever sent to the media server in an Authorization header); it must never be stored, logged or shown.
 */
export interface LiveSession {
  sessionId: string;
  quality: 'SUB' | 'MAIN';
  path: string;
  whepUrl: string;
  hlsUrl: string;
  token: string;
  iceServers: IceServer[];
  tokenExpiresAt: string;
  sessionEndsAt: string;
  isTestSource: boolean;
}

/** `live` comes from the backend; `test-pattern` exists only in demo builds. */
export type StreamGrant = ({ kind: 'live' } & LiveSession) | { kind: 'test-pattern'; expiresAt: string; isTestSource: true };

/** What the player reports about a session once it knows how it went. */
export interface StreamEvent {
  outcome: 'STARTED' | 'FAILED' | 'FALLBACK';
  protocol: 'WEBRTC' | 'HLS';
  startupMs?: number;
}

export interface LiveViewApi {
  readonly isDemo: boolean;
  // auth
  me(): Promise<User | null>;
  login(identifier: string, password: string): Promise<User>;
  logout(): Promise<void>;
  changePassword(currentPassword: string, newPassword: string): Promise<User>;
  completeAccountSetup(username: string, newPassword: string, confirmNewPassword: string): Promise<User>;
  // customer data
  listProjects(): Promise<ProjectListItem[]>;
  getSummary(projectId: string): Promise<HomeSummary>;
  getStages(projectId: string): Promise<Stage[]>;
  listPhotoDates(projectId: string): Promise<string[]>;
  listPhotos(projectId: string, query: PhotoQuery): Promise<Photo[]>;
  listReports(projectId: string): Promise<ReportListItem[]>;
  getReport(projectId: string, date: string): Promise<Report>;
  listInspections(projectId: string): Promise<Inspection[]>;
  listCameras(projectId: string): Promise<Camera[]>;
  getCameraStatus(projectId: string, cameraId: string): Promise<CameraStatus>;
  createStreamSession(projectId: string, cameraId: string, quality?: 'SUB' | 'MAIN'): Promise<StreamGrant>;
  /** `keepalive` lets the request outlive the page (used when the page is being closed or reloaded). */
  endStreamSession(projectId: string, cameraId: string, sessionId: string, opts?: { keepalive?: boolean }): Promise<void>;
  reportStreamEvent(projectId: string, cameraId: string, sessionId: string, event: StreamEvent): Promise<void>;
}
