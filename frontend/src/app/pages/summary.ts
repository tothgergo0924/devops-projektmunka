import { Component, OnInit, inject, signal } from '@angular/core';
import { Api, CategoryTotal, Summary } from '../api';
import { money } from '../labels';

/** Monthly totals per currency and per category, with a simple bar for each category. */
@Component({
  selector: 'app-summary',
  template: `
    <section class="card">
      <h1>Havi összesítő</h1>
      @if (months().length === 0) {
        <p>Még nincs tétel. Tölts fel egy CSV-fájlt az Importok oldalon.</p>
      } @else {
        <label class="row">
          Hónap
          <select (change)="select(monthOf($event))">
            @for (m of months(); track m) {
              <option [value]="m" [selected]="m === summary()?.month">{{ m }}</option>
            }
          </select>
        </label>
      }
    </section>

    @if (summary(); as s) {
      <section class="card">
        <h2>Pénznemenként</h2>
        <table>
          <thead>
            <tr><th>Pénznem</th><th class="num">Tételek</th><th class="num">Bevétel</th><th class="num">Kiadás</th><th class="num">Egyenleg</th></tr>
          </thead>
          <tbody>
            @for (t of s.totals; track t.currency) {
              <tr>
                <td>{{ t.currency }}</td>
                <td class="num">{{ t.count }}</td>
                <td class="num income">{{ format(t.income, t.currency) }}</td>
                <td class="num">{{ format(t.expense, t.currency) }}</td>
                <td class="num"><strong>{{ format(t.net, t.currency) }}</strong></td>
              </tr>
            }
          </tbody>
        </table>
      </section>

      <section class="card">
        <h2>Kategóriánként</h2>
        <table>
          <thead><tr><th>Kategória</th><th class="num">Tételek</th><th class="num">Összeg</th><th class="bar-cell"></th></tr></thead>
          <tbody>
            @for (c of s.categories; track $index) {
              <tr>
                <td>{{ c.category ?? 'Kategorizálatlan' }} <span class="hint">{{ c.currency }}</span></td>
                <td class="num">{{ c.count }}</td>
                <td class="num">{{ format(c.total, c.currency) }}</td>
                <td class="bar-cell"><div class="bar" [class.income]="c.total[0] !== '-'" [style.width.%]="barWidth(c, s)"></div></td>
              </tr>
            }
          </tbody>
        </table>
      </section>
    }
  `,
})
export class SummaryPage implements OnInit {
  private readonly api = inject(Api);

  readonly months = signal<string[]>([]);
  readonly summary = signal<Summary | null>(null);
  readonly format = money;

  ngOnInit(): void {
    this.api.months().subscribe((months) => {
      this.months.set(months);
      if (months.length > 0) {
        this.select(months[0]);
      }
    });
  }

  select(month: string): void {
    this.api.summary(month).subscribe((summary) => this.summary.set(summary));
  }

  monthOf(event: Event): string {
    return (event.target as HTMLSelectElement).value;
  }

  /** Bar length relative to the largest category total of the same currency. */
  barWidth(category: CategoryTotal, summary: Summary): number {
    const largest = Math.max(
      ...summary.categories.filter((c) => c.currency === category.currency).map((c) => Math.abs(Number(c.total))),
    );
    return largest === 0 ? 0 : (Math.abs(Number(category.total)) / largest) * 100;
  }
}
