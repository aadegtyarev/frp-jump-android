# Shared device catalog and WB Cloud services

Status: approved for implementation from the accepted device and tunnel mockup.

## Behavior and scenarios

- Devices lists FRP by profile and WB Cloud by organization. The picker is no longer required to find a device. Profiles remain manageable in Settings.
- Load cloud organizations first, then load controllers only for the organization opened by the user. Use existing pagination and the count returned with its first page. Search and online filtering must cover the selected cloud organization.
- A device opens its filtered Tunnels list. Both providers share the card layout. FRP supports its existing service types and controls. An authorized WB Cloud controller starts with SSH (Terminal and Files) and Web. Additional cloud services are web ports. The common add entry point opens a cloud form labelled New web tunnel, with a web-service port and optional name.
- Reuse the profile-scoped inventory, terminal, Files and web routes. Keep access checks and account-owned browser validation on cloud actions. Offline, stale, removed or inaccessible controllers retain current behavior. Catalog navigation never creates a remote connection.

## Boundaries

Affected surfaces: [Devices, profiles, cloud access and Tunnels](../../contract.md), [Files](../../files-contract.md#wb-cloud), and the [design tokens](../../design/tokens.md). Keep stored FRP configurations, FRP tunnel control, and assistant operations working as they do today. Do not add arbitrary TCP, MQTT or agent control for WB Cloud. Cloud connections use no local port reservation.

## Slices and verification

1. Route cloud controller selection into Tunnels and show built-in service cards using shared presentation and capability-aware actions.
2. Shared Devices catalog with profile grouping, organization paging, and existing device actions.
3. Add web-port configuration and opening via the cloud adapter. Verify port ownership and destination validation in the adapter.

Run focused projection, paging and route tests plus screen tests with synthetic FRP and WB Cloud data. Check both provider paths, including an organization with at least 200 controllers, and compare the screens to the accepted mockup.
