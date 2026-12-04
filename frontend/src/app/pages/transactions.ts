import { Component, OnInit, inject, signal } from '@angular/core';
import { Api, Category, Transaction } from '../api';
import { money } from '../labels';

/** The transactions of a month; the category can be set by hand (the rules then leave it alone). */
@Component({
  selector: 'app-transactions',
  template: `
    <section class="card">
      <h1>Tételek</h1>
      @if (months().length === 0) {
        <p>Még nincs tétel. Tölts fel egy CSV-fájlt az Importok oldalon.</p>
      } @else {
        <label class="row">
          Hónap
          <select (change)="select(monthOf($event))">
            @for (m of months(); track m) {
              <option [value]="m" [selected]="m === month()">{{ m }}</option>
            }
          </select>
        </label>
        <table>
          <thead>
            <tr><th>Dátum</th><th>Leírás</th><th>Partner</th><th class="num">Összeg</th><th>Kategória</th></tr>
          </thead>
          <tbody>
            @for (t of transactions(); track t.id) {
              <tr>
                <td>{{ t.date }}</td>
                <td>{{ t.description }}</td>
                <td>{{ t.partner }}</td>
                <td class="num" [class.income]="t.amount[0] !== '-'">{{ format(t.amount, t.currency) }}</td>
                <td>
                  <select (change)="setCategory(t, categoryOf($event))">
                    <option value="" [selected]="!t.categoryManual">
                      {{ t.categoryManual ? '— szabály szerint —' : (t.categoryName ?? '— nincs —') }}
                    </option>
                    @for (c of categories(); track c.id) {
                      <option [value]="c.id" [selected]="t.categoryManual && c.id === t.categoryId">{{ c.name }} (kézi)</option>
                    }
                  </select>
                </td>
              </tr>
            }
          </tbody>
        </table>
      }
    </section>
  `,
})
export class TransactionsPage implements OnInit {
  private readonly api = inject(Api);

  readonly months = signal<string[]>([]);
  readonly month = signal<string | null>(null);
  readonly transactions = signal<Transaction[]>([]);
  readonly categories = signal<Category[]>([]);
  readonly format = money;

  ngOnInit(): void {
    this.api.categories().subscribe((categories) => this.categories.set(categories));
    this.api.months().subscribe((months) => {
      this.months.set(months);
      if (months.length > 0) {
        this.select(months[0]);
      }
    });
  }

  select(month: string): void {
    this.month.set(month);
    this.api.transactions(month).subscribe((transactions) => this.transactions.set(transactions));
  }

  setCategory(transaction: Transaction, categoryId: number | null): void {
    const month = this.month();
    this.api.setCategory(transaction.id, categoryId).subscribe(() => {
      if (month !== null) {
        this.select(month);
      }
    });
  }

  monthOf(event: Event): string {
    return (event.target as HTMLSelectElement).value;
  }

  categoryOf(event: Event): number | null {
    const value = (event.target as HTMLSelectElement).value;
    return value === '' ? null : Number(value);
  }
}
