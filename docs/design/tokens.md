# Design tokens

Use the Android [palette](../../app/src/main/java/ru/adsrv/frpjump/ui/Palette.kt), Roboto and the existing header controls.

## Main tab header

Devices, Tunnels and Sessions use the same [frame and metrics](../../app/src/main/java/ru/adsrv/frpjump/ui/SectionHeader.kt). The frame has 8 dp of space above and below the row and 16 dp of horizontal padding after system insets. Standard control faces are 38 dp high with a 10 dp corner radius and 48 dp minimum touch targets. Adjacent frames have a 10 dp visible gap. Joined actions share their outer frame and keep a separate touch target for each action.

The Settings gear aligns across all three normal headers at the same standard portrait viewport. Search labels can give way to the icon while the accessible name and query stay available. Larger text can grow a control or reflow the row to keep every action reachable.

## Settings entry

Use the framed [SettingsGear](../../app/src/main/java/ru/adsrv/frpjump/ui/SectionHeader.kt) at the end of the Devices, Tunnels and Sessions headers. The 38 dp surface uses the card and outline colors and the 22 dp outlined gear uses the ink color. The touch target is 48 dp and the corner radius is 10 dp. The shared Settings destination returns to the invoking tab.

## Devices catalog

Use the standard header controls for search, group filter, online and
Settings. Collapsible group headings show the profile colour, group name,
source and a count when available. Use the same compact device rows for
FRP profiles and WB Cloud organizations.

## WB Cloud controller services

Opening a controller takes the owner to its Tunnels scope under the shared
header. Built-in SSH and Web use the standard card surface. Log in through
Terminal or Files on the SSH card and open HomeUI from the Web card. Cloud
web services use the Web card layout with the service title and port. The
controller's add button opens New web tunnel with a web service port and
an optional name. Use the shared field, sheet and Save controls. Keep
progress and cancellation reachable when search filters the cards.
