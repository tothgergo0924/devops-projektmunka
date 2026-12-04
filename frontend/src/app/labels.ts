import { ImportJob, ImportStatus } from './api';

/** Hungarian texts for the backend's codes. */

const STATUS: Record<ImportStatus, string> = {
  UPLOADING: 'Feltöltés…',
  QUEUED: 'Várakozik',
  RUNNING: 'Feldolgozás',
  COMPLETED: 'Kész',
  COMPLETED_WITH_ERRORS: 'Kész, hibás sorokkal',
  FAILED: 'Sikertelen',
};

const CODES: Record<string, string> = {
  EMPTY_FILE: 'üres fájl',
  ENCODING_INVALID: 'nem UTF-8 kódolású',
  HEADER_INVALID: 'hibás fejléc (hiányzó vagy ismétlődő oszlop)',
  PROCESSING_ERROR: 'feldolgozási hiba',
  ROW_MALFORMED: 'hibás sorszerkezet (idézőjel)',
  FIELD_COUNT: 'a mezők száma eltér a fejlécétől',
  DATE_INVALID: 'érvénytelen dátum',
  AMOUNT_INVALID: 'érvénytelen összeg',
  AMOUNT_OUT_OF_RANGE: 'az összeg 0 vagy túl nagy',
  CURRENCY_INVALID: 'érvénytelen pénznem',
  DESCRIPTION_MISSING: 'hiányzó leírás',
  DESCRIPTION_TOO_LONG: 'túl hosszú leírás (max. 500 karakter)',
  PARTNER_TOO_LONG: 'túl hosszú partner (max. 200 karakter)',
};

export function codeLabel(code: string | null): string {
  return code === null ? '' : (CODES[code] ?? code);
}

export function statusLabel(job: ImportJob): string {
  if (job.status === 'RUNNING') {
    return `${STATUS.RUNNING} (${job.nextPart}/${job.partCount})`;
  }
  if (job.status === 'FAILED') {
    return `${STATUS.FAILED}: ${codeLabel(job.failure)}`;
  }
  return STATUS[job.status];
}

export function isActive(job: ImportJob): boolean {
  return job.status === 'UPLOADING' || job.status === 'QUEUED' || job.status === 'RUNNING';
}

export function money(amount: string, currency: string): string {
  return new Intl.NumberFormat('hu-HU', {
    style: 'currency',
    currency,
    maximumFractionDigits: currency === 'HUF' ? 0 : 2,
  }).format(Number(amount));
}
