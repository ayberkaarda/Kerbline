const CLOCK = new Intl.DateTimeFormat('en-GB', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });
const DAY = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'long' });

const MINUTE = 60_000;

export const millis = (time: string | number) => (typeof time === 'number' ? time : Date.parse(time));

/** 18:42, on the clock of the person who looks. */
export const clock = (time: string | number) => CLOCK.format(millis(time));

/** With the day if that is another one: 27 December, 18:42. */
export function clockOn(time: string | number, now: number): string {
  const day = DAY.format(millis(time));
  return day === DAY.format(now) ? clock(time) : `${day}, ${clock(time)}`;
}

/** 38 s, 4 min 12 s, 2 h 5 min. */
export function lasting(milliseconds: number): string {
  const seconds = Math.max(Math.floor(milliseconds / 1_000), 0);
  if (seconds < 60) return `${seconds} s`;
  const minutes = Math.floor(seconds / 60);
  if (minutes < 10) return seconds % 60 === 0 ? `${minutes} min` : `${minutes} min ${seconds % 60} s`;
  if (minutes < 60) return `${minutes} min`;
  const hours = Math.floor(minutes / 60);
  return minutes % 60 === 0 ? `${hours} h` : `${hours} h ${minutes % 60} min`;
}

/** The minutes between two times as a clock shows them, so that a sentence never contradicts itself. */
export const minutesBetween = (from: string | number, to: string | number) =>
  Math.floor(millis(to) / MINUTE) - Math.floor(millis(from) / MINUTE);

/** How an arrival keeps a promise: 9 min spare, on the minute, 2 min late. */
export function spare(arrives: string | number, due: string | number): { late: boolean; text: string } {
  const minutes = minutesBetween(arrives, due);
  if (millis(arrives) > millis(due)) {
    return { late: true, text: minutes === 0 ? 'under 1 min late' : `${-minutes} min late` };
  }
  return { late: false, text: minutes === 0 ? 'no time to spare' : `${minutes} min spare` };
}
