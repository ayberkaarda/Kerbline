import type { Assignment, Candidate, Courier, Order } from '../api/client';
import { explained, isValid, obstacle, points, type Term, TERMS, weighted } from './candidates';
import { isPlanned } from './story';

interface Props {
  order: Order;
  candidates: Candidate[];
  /** How many are not shown yet. */
  more: number;
  onMore: () => void;
  holder: string | null;
  current: Assignment | undefined;
  chosen: Candidate | undefined;
  couriers: ReadonlyMap<string, Courier> | undefined;
  assignments: Assignment[];
  onPick: (courierId: string) => void;
}

const HEADS: Record<Term, [string, string]> = {
  riding: ['Extra', 'riding'],
  waiting: ['', 'Waiting'],
  delay: ['Delay to', 'others'],
  tight: ['Tight', 'promise'],
  late: ['', 'Late'],
};

/** What the one who has the order is called in the comparison. */
function role(order: Order, current: Assignment | undefined): string {
  if (order.pinned) return 'Pinned';
  if (current && !isPlanned(current)) return 'By hand';
  return order.state === 'OFFERED' ? 'Offered' : order.state === 'DELIVERED' ? 'Delivered' : 'Accepted';
}

/** Nearly nobody is late, and then the column only takes room. */
const terms = (candidates: Candidate[]): Term[] => [
  'riding',
  'waiting',
  'delay',
  'tight',
  ...(candidates.some((each) => isValid(each) && weighted(each, 'late') >= 0.05) ? (['late'] as const) : []),
];

function Explanation({ order, candidates, chosen, couriers, assignments }: Props) {
  if (!chosen) return null;
  return (
    <p className="cost-why" aria-live="polite">
      <b>{chosen.courierId}.</b>{' '}
      {explained(chosen, candidates, order, assignments, couriers?.get(chosen.courierId))}
    </p>
  );
}

const More = ({ more, onMore }: Props) =>
  more > 0 ? (
    <button type="button" className="text-button cost-more" onClick={onMore}>
      Show {more} more
    </button>
  ) : null;

export function CostTable(props: Props) {
  const { order, candidates, holder, current, chosen, couriers, onPick } = props;
  const columns = terms(candidates);
  return (
    <>
      <Explanation {...props} />
      <div className="wide">
        <table className="cost-table">
          <thead>
            <tr>
              <th scope="col">Courier</th>
              {columns.map((term) => (
                <th key={term} scope="col">
                  {HEADS[term][0]} <br />
                  {HEADS[term][1]}
                </th>
              ))}
              <th scope="col">Cost</th>
            </tr>
          </thead>
          <tbody>
            {candidates.map((candidate) => {
              const { courierId } = candidate;
              const valid = isValid(candidate);
              const why = obstacle(candidate, order, couriers?.get(courierId));
              const on = courierId === chosen?.courierId;
              return (
                <tr key={courierId} className={on ? 'chosen' : ''}>
                  <th scope="row" colSpan={valid ? 1 : columns.length + 1}>
                    <button
                      type="button"
                      aria-pressed={on}
                      onClick={() => {
                        onPick(courierId);
                      }}
                    >
                      <b>{courierId}</b>{' '}
                      {courierId === holder && <span className="cost-role">{role(order, current)}</span>}
                      {why !== null && <span className="cost-obstacle">{why}</span>}
                    </button>
                  </th>
                  {valid &&
                    columns.map((term) => (
                      <td key={term} className={points(weighted(candidate, term)) === '0.0' ? 'muted' : ''}>
                        {points(weighted(candidate, term))}
                      </td>
                    ))}
                  <td>
                    {valid ? <b>{points(candidate.cost?.total ?? 0)}</b> : <span className="muted">Out</span>}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
      <More {...props} />
    </>
  );
}

/** The same for a phone: one row for each courier, and the parts of the cost under the chosen one. */
export function CostList(props: Props) {
  const { order, candidates, holder, current, chosen, couriers, onPick } = props;
  return (
    <>
      <ul className="cost-list">
        {candidates.map((candidate) => {
          const { courierId } = candidate;
          const valid = isValid(candidate);
          const on = courierId === chosen?.courierId;
          return (
            <li key={courierId} className={on ? 'chosen' : ''}>
              <button
                type="button"
                aria-expanded={on}
                onClick={() => {
                  onPick(courierId);
                }}
              >
                <b>{courierId}</b>
                <span className="cost-role">{courierId === holder && role(order, current)}</span>
                {valid ? (
                  <b>{points(candidate.cost?.total ?? 0)}</b>
                ) : (
                  <span className="muted">{obstacle(candidate, order, couriers?.get(courierId))}</span>
                )}
              </button>
              {on && (
                <div className="cost-parts">
                  <Explanation {...props} />
                  {valid && (
                    <dl>
                      {terms(candidates).map((term) => (
                        <div key={term}>
                          <dt>{TERMS[term]}</dt>
                          <dd>{points(weighted(candidate, term))}</dd>
                        </div>
                      ))}
                    </dl>
                  )}
                </div>
              )}
            </li>
          );
        })}
      </ul>
      <More {...props} />
    </>
  );
}
