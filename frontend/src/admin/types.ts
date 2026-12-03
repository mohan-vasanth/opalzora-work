/** Admin API contracts. Field names mirror the backend DTOs (see docs/phase-4g-rca.md §3). */
import type { Inspection, InspectionStage, Photo, Report, ReportListItem, Stage } from '../api/types';

export type { Inspection, InspectionStage, Photo, Report, ReportListItem, Stage };

export type ProjectStatus = 'PLANNED' | 'ACTIVE' | 'ON_HOLD' | 'COMPLETED';
export type StageStatus = 'UPCOMING' | 'IN_PROGRESS' | 'COMPLETED';
export const PROJECT_STATUSES: ProjectStatus[] = ['PLANNED', 'ACTIVE', 'ON_HOLD', 'COMPLETED'];
export const STAGE_STATUSES: StageStatus[] = ['UPCOMING', 'IN_PROGRESS', 'COMPLETED'];
export const INSPECTION_STAGES: InspectionStage[] = ['FOUNDATION', 'REINFORCEMENT', 'CONCRETE_WORK', 'MASONRY', 'PLUMBING', 'ELECTRICAL'];

export interface Customer {
  id: string;
  fullName: string;
  email: string;
  phone: string | null;
  active: boolean;
  mustChangePassword: boolean;
  projectCount: number;
  createdAt: string;
}

export interface Paged<T> {
  items: T[];
  total: number;
  page: number;
  size: number;
}

export interface CustomerWithPassword {
  customer: Customer;
  temporaryPassword: string;
}

export interface AdminProject {
  id: string;
  customerId: string;
  customerName: string;
  projectName: string;
  projectLocation: string;
  projectType: string | null;
  builtUpAreaSqft: number | null;
  startDate: string | null;
  expectedCompletionDate: string | null;
  status: ProjectStatus;
  progressPercentage: number;
  viewingHours: { start: string; end: string; timezone: string };
  createdAt: string;
}

export interface ProjectInput {
  customerId: string;
  projectName: string;
  projectLocation: string;
  projectType?: string | null;
  builtUpAreaSqft?: number | null;
  startDate?: string | null;
  expectedCompletionDate?: string | null;
  status?: ProjectStatus;
  progressPercentage?: number;
  viewingStart?: string;
  viewingEnd?: string;
  timezone?: string;
}

export interface UploadResult {
  fileName: string;
  status: 'CREATED' | 'REJECTED' | 'FAILED';
  reason: string | null;
}

export interface UploadResponse {
  created: number;
  rejected: number;
  results: UploadResult[];
}

export interface PhotoUploadInput {
  files: File[];
  captions: string[];
  photoDate: string;
  stageId?: string;
  takenAt?: string;
}

export interface ReportInput {
  reportDate?: string;
  workCompleted: string[];
  manpower: { role: string; headcount: number }[];
  materials: { material: string; quantity: number; unit: string }[];
  siteProgressSummary: string | null;
  progressPercentage: number;
  nextDayPlan: string[];
  remarks: string | null;
}

export interface InspectionInput {
  status: StageStatus;
  inspectionDate: string | null;
  inspectedBy: string | null;
  remarks: string | null;
}

export interface ChecklistInput {
  item: string;
  isCompleted: boolean;
  remarks: string | null;
}

export interface ChecklistItem {
  id: string;
  item: string;
  isCompleted: boolean;
  remarks: string | null;
}

/** GET /api/admin/dashboard/summary — whole-system totals (counts only). */
export interface DashboardSummary {
  totalPhotos: number;
  totalReports: number;
  pendingInspections: number;
  completedInspections: number;
}

export interface AuditRow {
  id: number;
  actorId: string | null;
  actorRole: string | null;
  action: string;
  entityType: string;
  entityId: string | null;
  projectId: string | null;
  details: Record<string, unknown>;
  ipAddress: string | null;
  createdAt: string;
}

export interface CustomerQuery {
  q?: string;
  page?: number;
  size?: number;
}

export interface ProjectQuery extends CustomerQuery {
  customerId?: string;
  status?: ProjectStatus;
}

// ------------------------------------------------------------------ CCTV (admin cameras, sites, gateways)
// Mirrors backend/.../camera/admin/AdminCameraDtos.java. No type here can carry a stream address: credentials are
// write-only, and the API only reports whether one is stored.

export type CameraConnection = 'BROADBAND' | '4G' | '5G' | 'UNKNOWN';
export type CameraCodec = 'H264' | 'H265' | 'UNKNOWN';
export type StreamKind = 'SUB' | 'MAIN';
export type GatewayStatus = 'PENDING' | 'ONLINE' | 'OFFLINE' | 'REVOKED';
export type SetupGap = 'GATEWAY' | 'SUB_SOURCE' | 'MAIN_SOURCE';
export const CONNECTION_TYPES: CameraConnection[] = ['BROADBAND', '4G', '5G', 'UNKNOWN'];
export const CODECS: CameraCodec[] = ['H264', 'H265', 'UNKNOWN'];

export interface CameraSettings {
  streamingEnabled: boolean;
  credentialStorageConfigured: boolean;
}

export interface CameraSite {
  id: string;
  name: string;
  location: string | null;
  connectionType: CameraConnection;
  active: boolean;
  gatewayCount: number;
  cameraCount: number;
  createdAt: string;
}

export interface SiteInput {
  name: string;
  location: string | null;
  connectionType: CameraConnection;
  active: boolean;
}

export interface CameraGateway {
  id: string;
  siteId: string;
  siteName: string;
  name: string;
  tunnelIp: string;
  wgPublicKey: string | null;
  status: GatewayStatus;
  lastSeenAt: string | null;
  agentVersion: string | null;
  cameraCount: number;
  createdAt: string;
}

export interface GatewayInput {
  name: string;
  tunnelIp: string;
  wgPublicKey: string | null;
}

/** Whether a stream is stored for the camera: presence, key version and time only. */
export interface SourceInfo {
  configured: boolean;
  keyVersion: number | null;
  updatedAt: string | null;
}

export interface CameraSetup {
  complete: boolean;
  missing: SetupGap[];
}

export interface AdminCamera {
  id: string;
  projectId: string;
  projectName: string;
  customerName: string;
  name: string;
  identifier: string;
  position: number;
  active: boolean;
  testSource: boolean;
  site: { id: string; name: string } | null;
  gateway: { id: string; name: string; status: GatewayStatus } | null;
  brand: string | null;
  model: string | null;
  codec: CameraCodec;
  mainEnabled: boolean;
  subSource: SourceInfo;
  mainSource: SourceInfo;
  setup: CameraSetup;
  createdAt: string;
  updatedAt: string;
}

export interface CameraInput {
  name: string;
  identifier: string;
  position?: number | null;
  siteId: string | null;
  gatewayId: string | null;
  brand: string | null;
  model: string | null;
  codec: CameraCodec;
  mainEnabled: boolean;
  testSource: boolean;
}

export interface CameraQuery {
  projectId?: string;
  siteId?: string;
  active?: boolean;
  q?: string;
  page?: number;
  size?: number;
}

/** What the server says after storing or removing a stream address. The address itself is never returned. */
export interface SourceResult {
  kind: StreamKind;
  configured: boolean;
  keyVersion: number | null;
  updatedAt: string | null;
}

export interface CameraTestResult {
  mode: 'CONFIGURATION_ONLY';
  ready: boolean;
  checks: { name: string; ok: boolean; message: string }[];
  liveTest: 'NOT_AVAILABLE_YET';
}
