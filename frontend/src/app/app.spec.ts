import { provideHttpClient } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { ImportJob } from './api';
import { App } from './app';
import { AuthService, basicToken } from './auth';
import { isActive, statusLabel } from './labels';

describe('App', () => {
  beforeEach(async () => {
    sessionStorage.clear();
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [provideRouter([]), provideHttpClient()],
    }).compileComponents();
  });

  it('shows only the brand while logged out', async () => {
    const fixture = TestBed.createComponent(App);
    await fixture.whenStable();
    const element = fixture.nativeElement as HTMLElement;
    expect(element.querySelector('.brand')?.textContent).toContain('Kiadásfigyelő');
    expect(element.querySelector('nav')).toBeNull();
  });

  it('logging out clears the stored credentials', () => {
    sessionStorage.setItem('kiadasfigyelo.token', 'x');
    const auth = TestBed.inject(AuthService);
    auth.logout();
    expect(auth.loggedIn()).toBe(false);
    expect(sessionStorage.getItem('kiadasfigyelo.token')).toBeNull();
  });
});

describe('basicToken', () => {
  it('encodes the credentials as UTF-8 Base64', () => {
    expect(basicToken('anna', 'jelszó')).toBe('YW5uYTpqZWxzesOz');
  });
});

describe('labels', () => {
  const job = (status: ImportJob['status']): ImportJob => ({
    id: 1, fileName: 'a.csv', status, failure: status === 'FAILED' ? 'HEADER_INVALID' : null,
    partCount: 4, nextPart: 1, totalRows: 0, importedRows: 0, duplicateRows: 0, errorRows: 0,
    attempts: 1, createdAt: '', finishedAt: null,
  });

  it('shows the progress of a running job and the reason of a failed one', () => {
    expect(statusLabel(job('RUNNING'))).toBe('Feldolgozás (1/4)');
    expect(statusLabel(job('FAILED'))).toContain('hibás fejléc');
  });

  it('treats queued and running jobs as active', () => {
    expect(isActive(job('QUEUED'))).toBe(true);
    expect(isActive(job('COMPLETED'))).toBe(false);
  });
});
