import { vi } from 'vitest';
import type { AdminApi } from '../admin/adminApi';
import type { AdminCamera, AdminProject, CameraGateway, CameraSite, Customer } from '../admin/types';

export const customer = (over: Partial<Customer> = {}): Customer => ({
  id: 'c-1', fullName: 'Priya Raman', email: 'priya@opalzora.test', phone: '98765 43210', active: true,
  mustChangePassword: true, projectCount: 1, createdAt: '2026-12-01T05:00:00Z', ...over,
});

export const project = (over: Partial<AdminProject> = {}): AdminProject => ({
  id: 'p-1', customerId: 'c-1', customerName: 'Priya Raman', projectName: 'Raman Residence', projectLocation: 'Trichy',
  projectType: 'Residential', builtUpAreaSqft: 1800, startDate: '2026-12-01', expectedCompletionDate: '2027-09-30', status: 'ACTIVE',
  progressPercentage: 24, viewingHours: { start: '09:00', end: '17:00', timezone: 'Asia/Kolkata' }, createdAt: '2026-12-01T05:00:00Z', ...over,
});

/** A made-up agent token for tests. */
export const AGENT_TOKEN = 'lvgw_TestOnlyAgentTokenNotARealOne0123456789abc';

export const cameraSite = (over: Partial<CameraSite> = {}): CameraSite => ({
  id: 's-1', name: 'Hyderabad Plot 12', location: 'Gachibowli', connectionType: 'BROADBAND', active: true, gatewayCount: 1, cameraCount: 2,
  createdAt: '2026-12-01T05:00:00Z', ...over,
});

export const cameraGateway = (over: Partial<CameraGateway> = {}): CameraGateway => ({
  id: 'g-1', siteId: 's-1', siteName: 'Hyderabad Plot 12', name: 'Mini PC 1', tunnelIp: '10.8.0.11', wgPublicKey: null, status: 'PENDING',
  lastSeenAt: null, agentVersion: null, cameraCount: 1, createdAt: '2026-12-01T05:00:00Z', ...over,
});

/** A fully set-up, enabled camera by default; override for other states. No field can hold a stream address. */
export const adminCamera = (over: Partial<AdminCamera> = {}): AdminCamera => ({
  id: 'cam-1', projectId: 'p-1', projectName: 'Raman Residence', customerName: 'Priya Raman', name: 'Front gate', identifier: 'CAM 01', position: 1,
  active: true, testSource: false, site: { id: 's-1', name: 'Hyderabad Plot 12' }, gateway: { id: 'g-1', name: 'Mini PC 1', status: 'PENDING' },
  brand: 'Hikvision', model: 'DS-2CD2143', codec: 'H264', mainEnabled: false,
  subSource: { configured: true, keyVersion: 1, updatedAt: '2026-12-02T05:00:00Z' }, mainSource: { configured: false, keyVersion: null, updatedAt: null },
  setup: { complete: true, missing: [] }, createdAt: '2026-12-01T05:00:00Z', updatedAt: '2026-12-02T05:00:00Z', ...over,
});

/** An AdminApi where every method is a spy returning sensible data; override per test. */
export function makeAdminApi(over: Partial<AdminApi> = {}): AdminApi & { [K in keyof AdminApi]: ReturnType<typeof vi.fn> } {
  const customers = [customer(), customer({ id: 'c-2', fullName: 'Arun Kumar', email: 'arun@opalzora.test', active: false }), customer({ id: 'c-3', fullName: 'Meena S', email: 'meena@opalzora.test' })];
  const base: AdminApi = {
    listCustomers: async (q) => ({ items: customers.filter((c) => !q.q || c.fullName.toLowerCase().includes(q.q.toLowerCase())), total: customers.length, page: q.page ?? 0, size: q.size ?? 20 }),
    getCustomer: async (id) => customers.find((c) => c.id === id) ?? customers[0],
    createCustomer: async (i) => ({ customer: customer({ id: 'c-new', fullName: i.fullName, email: i.email }), temporaryPassword: i.temporaryPassword }),
    updateCustomer: async (id, i) => customer({ id, fullName: i.fullName, phone: i.phone }),
    setCustomerActive: async (id, active) => ({ customer: customer({ id, active }), providerSynced: true }),
    resetCustomerPassword: async (id) => ({ customer: customer({ id }), temporaryPassword: 'Rs3nBv8TqYk6HdJm' }),
    listProjects: async (q) => {
      const all = [project(), project({ id: 'p-2', projectName: 'Second Villa', status: 'PLANNED' })];
      const items = all.filter((p) => !q.status || p.status === q.status);
      return { items, total: items.length, page: 0, size: q.size ?? 20 };
    },
    getProject: async () => project(),
    createProject: async () => project(),
    updateProject: async () => project(),
    setProjectStatus: async () => project(),
    listStages: async () => [],
    updateStage: async () => [],
    listPhotoDates: async () => [],
    listPhotos: async () => [],
    uploadPhotos: async () => ({ created: 0, rejected: 0, results: [] }),
    deletePhoto: async () => undefined,
    listReports: async () => [],
    getReport: async () => { throw new Error('not stubbed'); },
    createReport: async () => { throw new Error('not stubbed'); },
    updateReport: async () => { throw new Error('not stubbed'); },
    listInspections: async () => [],
    createInspection: async () => { throw new Error('not stubbed'); },
    updateInspection: async () => { throw new Error('not stubbed'); },
    addChecklistItem: async () => { throw new Error('not stubbed'); },
    updateChecklistItem: async () => { throw new Error('not stubbed'); },
    deleteChecklistItem: async () => undefined,
    uploadInspectionPhotos: async () => ({ created: 0, rejected: 0, results: [] }),
    deleteInspectionPhoto: async () => undefined,
    listAudit: async () => [],
    getDashboardSummary: async () => ({ totalPhotos: 42, totalReports: 17, pendingInspections: 11, completedInspections: 6 }),
    getCameraSettings: async () => ({ streamingEnabled: false, credentialStorageConfigured: true }),
    listCameras: async (q) => {
      const all = [
        adminCamera(),
        adminCamera({ id: 'cam-2', name: 'Back yard', identifier: 'CAM 02', position: 2, active: false, setup: { complete: false, missing: ['GATEWAY', 'SUB_SOURCE'] }, site: null, gateway: null, subSource: { configured: false, keyVersion: null, updatedAt: null } }),
      ];
      const items = all.filter((c) => (q.active === undefined || c.active === q.active) && (!q.q || c.name.toLowerCase().includes(q.q.toLowerCase())));
      return { items, total: items.length, page: q.page ?? 0, size: q.size ?? 20 };
    },
    createCamera: async (projectId, i) => adminCamera({ id: 'cam-new', projectId, name: i.name, identifier: i.identifier, active: false, setup: { complete: false, missing: ['GATEWAY', 'SUB_SOURCE'] } }),
    updateCamera: async (id, i) => adminCamera({ id, name: i.name, identifier: i.identifier }),
    setCameraActive: async (id, active) => adminCamera({ id, active }),
    moveCamera: async (id, projectId) => adminCamera({ id, projectId, active: false }),
    setCameraSource: async (_id, kind) => ({ kind, configured: true, keyVersion: 1, updatedAt: '2026-12-03T05:00:00Z' }),
    removeCameraSource: async (_id, kind) => ({ kind, configured: false, keyVersion: null, updatedAt: null }),
    testCamera: async () => ({ mode: 'CONFIGURATION_ONLY', ready: true, liveTest: 'NOT_AVAILABLE_YET', checks: [{ name: 'GATEWAY', ok: true, message: 'A gateway is assigned.' }] }),
    listCameraSites: async () => [cameraSite(), cameraSite({ id: 's-2', name: 'Chennai Yard', connectionType: '4G', gatewayCount: 0, cameraCount: 0 })],
    createCameraSite: async (i) => cameraSite({ id: 's-new', name: i.name, location: i.location, connectionType: i.connectionType, active: i.active }),
    updateCameraSite: async (id, i) => cameraSite({ id, name: i.name, location: i.location, connectionType: i.connectionType, active: i.active }),
    listCameraGateways: async (siteId) => [cameraGateway(), cameraGateway({ id: 'g-2', siteId: 's-2', siteName: 'Chennai Yard', name: 'Mini PC 2', tunnelIp: '10.8.0.12', status: 'REVOKED' })].filter((g) => !siteId || g.siteId === siteId),
    registerCameraGateway: async (siteId, i) => cameraGateway({ id: 'g-new', siteId, name: i.name, tunnelIp: i.tunnelIp, wgPublicKey: i.wgPublicKey }),
    updateCameraGateway: async (id, i) => cameraGateway({ id, name: i.name, tunnelIp: i.tunnelIp, wgPublicKey: i.wgPublicKey }),
    revokeCameraGateway: async (id) => cameraGateway({ id, status: 'REVOKED' }),
    issueGatewayToken: async () => ({ token: AGENT_TOKEN }),
  };
  const merged = { ...base, ...over } as AdminApi;
  const spies = Object.fromEntries(Object.entries(merged).map(([k, fn]) => [k, vi.fn(fn as never)]));
  return spies as never;
}
