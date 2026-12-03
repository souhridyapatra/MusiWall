# PDF with text and labelled diagrams

**Created:** 12/3/2026 8:08:51  
**Updated:** 12/3/2026 8:58:04  
**Exported:** 12/3/2026 9:00:23  
**Link:** [https://claude.ai/chat/737087e5-22e9-4a64-bbc8-d932d08caf74](https://claude.ai/chat/737087e5-22e9-4a64-bbc8-d932d08caf74)  

## Assistant:

> 12/3/2026 8:58:04

> Reviewing earlier answers for errors.
>
> - Reviewing earlier answers for errors.
> - **Done**

# UF section of the ZLD plant

A Zero Liquid Discharge plant recovers water for reuse so that no liquid effluent leaves the site. These five sheets cover only the **ultrafiltration (UF)** step, which removes suspended solids, colloids and bacteria, but not dissolved salts.

## Main flow

**MBR filtrate → 19-T-010 → UF feed pumps → basket filters → UF skid → UF permeate tank**

| Sheet | Section | Purpose | Key instruments |
|---|---|---|---|
| 1 | Feed tank and pumps | Buffers MBR filtrate and pumps it forward | LT-007, PT-008, local PGs |
| 2 | Basket filters (1W+1S) | Protect the membranes from coarse particles | PT-009, pH, turbidity, analyser 012, DPT-001/002 |
| 3 | UF skid (12 modules) | Filters the water through the membranes | FT-003, FCV-001, PT-010/011, FT-005 |
| 4 | Air blowers (1W+1S) | Supply air to scour the membranes | PSVs, PGs, PT-012 |
| 5 | CIP tank and pumps | Prepare and circulate cleaning chemicals | LT-008, analyser 033, FT-006, PT-013 |

## UF operating modes

This is the typical UF sequence. The actual steps, timings and valve positions must come from the vendor's control philosophy.

1. **Filtration:** feed enters the modules, and clean permeate leaves from the top header. Solids build up on the membrane.
2. **Air scour:** blower air shakes the fibres to loosen the solids.
3. **Backwash:** water flows in reverse through the membrane, and the waste goes to the equalisation tank.
4. **Drain, refill and flush:** loosened solids are removed before filtration restarts.
5. **Chemically enhanced backwash (CEB):** a backwash with chemical dosing, with waste going to the collection tank.
6. **Clean-in-place (CIP):** a less frequent, longer clean, circulating chemical from 19-T-011 through the skid and back.

The on-off valves **19-PBV-023 to 032** on sheet 3 switch between these modes, so a PLC sequence is central to this system.

## Connections outside these sheets

The backwash pumps, permeate tank, collection tank and chemical transfer pumps are on other P&IDs. In many ZLD plants, UF permeate goes on to reverse osmosis, then evaporation and crystallisation, but these sheets don't show that.

## Proposed review order

1. Process measurements and missing instruments
2. Interlocks and pump or blower protection
3. Valve fail positions, feedbacks and mode sequencing
4. Tagging, signal types and symbol consistency
5. HOLDs and interfaces with other drawings

If available, please share the **control philosophy, cause and effect matrix, legend sheets and instrument index**. We can also start with the P&IDs alone, beginning with sheet 1; shall we?

Powered by Claude Exporter (https://www.ai-chat-exporter.net)
