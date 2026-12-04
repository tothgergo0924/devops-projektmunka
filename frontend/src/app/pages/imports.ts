import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { Api, ErrorLine, ImportJob } from '../api';
import { codeLabel, isActive, statusLabel } from '../labels';

/** Upload a CSV and follow its processing; the list refreshes itself while a job is running. */
@Component({
  selector: 'app-imports',
  template: `
    <section class="card">
      <h1>Importok</h1>
      <p class="hint">
        Bankszámla-kivonat feltöltése CSV-ben, ezekkel az oszlopokkal:
        <code>datum;osszeg;penznem;leiras;partner</code>
      </p>
      <div class="row">
        <input type="file" accept=".csv,text/csv" (change)="pick($event)" />
        <button (click)="upload()" [disabled]="file() === null || busy()">Feltöltés</button>
      </div>
      @if (message(); as m) {
        <p [class.error]="m.error">{{ m.text }}</p>
      }
    </section>

    <section class="card">
      <table>
        <thead>
          <tr>
            <th>Fájl</th>
            <th>Állapot</th>
            <th class="num">Sorok</th>
            <th class="num">Új</th>
            <th class="num">Duplikátum</th>
            <th class="num">Hibás</th>
          </tr>
        </thead>
        <tbody>
          @for (job of jobs(); track job.id) {
            <tr>
              <td>{{ job.fileName }}</td>
              <td>{{ status(job) }}</td>
              <td class="num">{{ job.totalRows }}</td>
              <td class="num">{{ job.importedRows }}</td>
              <td class="num">{{ job.duplicateRows }}</td>
              <td class="num">
                @if (job.errorRows > 0) {
                  <button class="link" (click)="showErrors(job)">{{ job.errorRows }}</button>
                } @else {
                  0
                }
              </td>
            </tr>
          } @empty {
            <tr><td colspan="6">Még nincs import.</td></tr>
          }
        </tbody>
      </table>

      @if (errors(); as e) {
        <h2>Hibás sorok – {{ e.fileName }}</h2>
        <table class="compact">
          <thead><tr><th class="num">Sor</th><th>Hiba</th></tr></thead>
          <tbody>
            @for (line of e.lines; track line.line) {
              <tr><td class="num">{{ line.line }}</td><td>{{ label(line.code) }}</td></tr>
            }
          </tbody>
        </table>
      }
    </section>
  `,
})
export class ImportsPage implements OnInit {
  private readonly api = inject(Api);

  readonly jobs = signal<ImportJob[]>([]);
  readonly file = signal<File | null>(null);
  readonly busy = signal(false);
  readonly message = signal<{ text: string; error: boolean } | null>(null);
  readonly errors = signal<{ fileName: string; lines: ErrorLine[] } | null>(null);

  readonly status = statusLabel;
  readonly label = codeLabel;

  constructor() {
    // While a job is queued or running, refresh the list every 1.5 seconds.
    const timer = setInterval(() => {
      if (this.jobs().some(isActive)) {
        this.refresh();
      }
    }, 1500);
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
  }

  ngOnInit(): void {
    this.refresh();
  }

  pick(event: Event): void {
    const files = (event.target as HTMLInputElement).files;
    this.file.set(files && files.length > 0 ? files[0] : null);
  }

  upload(): void {
    const file = this.file();
    if (file === null) {
      return;
    }
    this.busy.set(true);
    this.message.set(null);
    this.api.upload(file).subscribe({
      next: () => {
        this.busy.set(false);
        this.message.set({ text: 'Feltöltve, a feldolgozás a háttérben fut.', error: false });
        this.refresh();
      },
      error: (error: HttpErrorResponse) => {
        this.busy.set(false);
        const reason =
          error.status === 422
            ? codeLabel((error.error as { code?: string } | null)?.code ?? null)
            : error.status === 413
              ? 'túl nagy fájl'
              : 'ismeretlen hiba';
        this.message.set({ text: `A fájlt nem lehetett feldolgozni: ${reason}.`, error: true });
        this.refresh();
      },
    });
  }

  showErrors(job: ImportJob): void {
    this.api.importErrors(job.id).subscribe((lines) => this.errors.set({ fileName: job.fileName, lines }));
  }

  private refresh(): void {
    this.api.imports().subscribe((jobs) => this.jobs.set(jobs));
  }
}
