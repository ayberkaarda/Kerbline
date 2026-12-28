# ADR-0015: A console with its own map

Status: accepted

## Context

A dispatcher has two questions: what needs me now, and why did this courier get that order. Both need a map, and most maps on the web come from a server of somebody else, who then learns where the console is used and can change the terms or be away.

## Decision

**The console is a static page** in `web/`, made with React, that uses the same API as everybody. nginx serves it and passes `/v1` on, so there is one origin, no CORS, and a policy that allows no other host.

**It draws the map itself.** `scripts/map` makes one file from the road file of the server, with water, parks and names of districts from OpenStreetMap: 340 KB, 120 KB compressed. The server rides on the same streets, so the way of a courier always follows a street that can be seen. Streets and ways are drawn on two canvases. Couriers, stops and signs are elements of the page above them. The couriers, the stops of the chosen one and the orders without a courier can be reached with the keyboard and read aloud.

**Moving things do not go through React.** It decides what is on the map. Where it is on the screen, thirty times a second or more, is the work of a small class that knows the view, the positions and which labels have room.

**The stream is the only source for the board.** After `ready` the board is loaded, and changes are put on top ([ADR-0012](0012-changes-as-they-happen.md)). When the connection is gone the page keeps the last state, says from when it is, and all times stand still with it. Nobody is told when a courier falls silent, so the page works that out itself, with the clock of the server.

**The key stays in the tab**, in `sessionStorage`, and is never part of an address. It is gone when the tab is closed. A script on the page could read it, which is why the policy allows only scripts of the console.

**An override takes two steps.** First what and why, then what it means for whom. The version of the courier that was on the screen goes with it ([ADR-0011](0011-people-can-overrule-the-plan.md)). If the plan has changed, the reason is kept and the costs are new. Only a refusal proves that nothing was stored. If the server failed or there was no answer, the page says that nobody knows, and loads the order again before somebody can decide a second time.

## Alternatives

- **Tiles from a map service.** Beautiful everywhere on earth, and one city needs none of that. It costs a request to another host for every look, and a style that hides the couriers.
- **Leaflet or MapLibre with our own tiles.** Both are good at what is not needed here, and need a server for tiles or a file that is much larger than this one. Signs that do not cover each other would still be our work.
- **Everything as SVG.** Simple up to some hundred lines. Five thousand streets make each step of a zoom slow.
- **Everything on a canvas.** Fast, and empty for a screen reader.
- **A session on the server with a cookie.** The key would be safe from scripts. It also needs a login, a store and protection against forged requests, for a tool that people open with a key.

## Consequences

- Another city needs both files, and a new build of the console.
- With more than forty couriers on the way only the way of the chosen one is drawn, because the API gives one way at a time.
- The weights in the table of costs, the limit of a minute and the five minutes of a tight promise are written down twice, here and in the server.
- The page is only as good as its connection. It has no offline mode.
