// Rough D12 shell for testing face detection (phase 2). All sizes in mm.
// Parts: "lower", "upper", "tray", "stand", or "assembly" to preview.
part = "assembly";

size = 52;          // between opposite faces
wall = 2;
lip_gap = 0.15;     // clearance of the lip inside the upper half

board = [21, 17.8, 1];          // XIAO circuit board
usb_tip = 23.9;                 // x of the USB socket mouth
usb_overhang = 1.3;             // socket sticks out past the board
board_z = -6.5;                 // underside of the board
tray_thickness = 1.8;
usb_hole = [13, 8];             // room for the cable's plug housing: width, height
battery = [36, 20, 5.3];

r = size / 2;
board_x = usb_tip - usb_overhang - board[0];
tray_z = board_z - tray_thickness;

// The 12 faces as [number, tilt from the top, direction]. Opposites add up to 13.
// Face 11 is at direction 0 and carries the USB hole.
faces = concat(
    [[1, 0, 0], [12, 180, 0]],
    [for (i = [0:4]) [2 + i, 63.435, 180 + 72 * i]],
    [for (i = [0:4]) [11 - i, 116.565, 72 * i]]
);

module die(radius) {
    intersection_for (f = faces)
        rotate([0, f[1], f[2]]) translate([0, 0, radius - 50]) cube(100, center = true);
}

module slab(z0, z1) {
    translate([-50, -50, z0]) cube([100, 100, z1 - z0]);
}

module usb_cut() {
    w = usb_hole[0];
    h = usb_hole[1];
    // Rounded slot whose top edge is at the split between the halves.
    hull()
        for (y = [-1, 1], z = [-h + 2, -2])
            translate([18, y * (w / 2 - 2), z]) rotate([0, 90, 0])
                cylinder(r = 2, h = 20, $fn = 24);
}

module numbers() {
    for (f = faces)
        rotate([0, f[1], f[2]]) translate([0, 0, r - 0.6])
            // Face 11's number is moved down, away from the USB hole.
            translate([f[0] == 11 ? 3.5 : 0, 0, 0]) rotate(90)
                linear_extrude(1)
                    text(f[0] == 6 || f[0] == 9 ? str(f[0], ".") : str(f[0]),
                         size = 9, halign = "center", valign = "center",
                         font = "Liberation Sans:style=Bold");
}

module shell() {
    difference() {
        die(r);
        die(r - wall);
        usb_cut();
        numbers();
    }
}

module lip() {
    inner = r - wall - lip_gap - 1.2;
    difference() {
        union() {
            // Lower part is fused to the wall, upper part slides into the other half.
            intersection() { die(r - wall + 0.01); slab(-2, 0); }
            intersection() { die(r - wall - lip_gap); slab(0, 3); }
        }
        die(inner);
        usb_cut();
    }
}

module lower() {
    intersection() { shell(); slab(-50, 0); }
    lip();
}

// Pins that hold the tray down when the die is closed.
module pins() {
    intersection() {
        die(r - wall + 0.01);
        for (p = [[-17, 0], [-5, 16], [-5, -16]])
            translate([p[0], p[1], board_z + 0.2]) cylinder(d = 5, h = 40, $fn = 32);
    }
}

module upper() {
    intersection() { shell(); slab(0, 50); }
    pins();
}

module tray() {
    difference() {
        union() {
            translate([0, 0, tray_z]) linear_extrude(tray_thickness)
                intersection() {
                    // Rests on the sloping walls at this height...
                    projection(cut = true) translate([0, 0, -tray_z]) die(r - wall - 0.1);
                    // ...and is small enough to pass through the lip.
                    circle(23.5, $fn = 120);
                }
            // Rim around three sides of the board; open on the USB side.
            translate([0, 0, board_z - 0.01]) difference() {
                translate([board_x - 1.4, -board[1] / 2 - 1.4, 0])
                    cube([18 - board_x + 1.4, board[1] + 2.8, 1.8]);
                translate([board_x - 0.2, -board[1] / 2 - 0.2, -1])
                    cube([board[0] + 0.4, board[1] + 0.4, 5]);
            }
        }
        // Opening for the battery wires later on.
        translate([board_x + 3, -4, tray_z - 1]) cube([6, 8, tray_thickness + 2]);
    }
}

// Holds the die with any face up while the cable hangs out of the side or bottom.
module stand() {
    difference() {
        union() {
            cylinder(d = 50, h = 2, $fn = 96);
            cylinder(d = 31, h = 45, $fn = 96);
        }
        translate([0, 0, -1]) cylinder(d = 27, h = 50, $fn = 96);
        translate([0, -9, 5]) cube([30, 18, 50]);
    }
}

// Where the board and battery end up, for the preview and for fit checks.
module electronics() {
    color("green") translate([board_x, -board[1] / 2, board_z]) cube(board);
    color("silver") translate([usb_tip - 7.4, -4.5, board_z + board[2]]) cube([7.4, 9, 3.2]);
    color("orange") translate([-battery[0] / 2 + 1, -battery[1] / 2, tray_z - battery[2]])
        cube(battery);
}

// Each printed part is turned so that it needs no supports.
if (part == "lower") translate([0, 0, r]) lower();
if (part == "upper") translate([0, 0, r]) rotate([180, 0, 0]) upper();
if (part == "tray") translate([0, 0, -tray_z]) tray();
if (part == "stand") stand();
if (part == "assembly") {
    lower();
    tray();
    electronics();
}
// Fit checks: both must be empty.
if (part == "check_electronics")
    intersection() { electronics(); union() { lower(); upper(); } }
if (part == "check_tray")
    intersection() { tray(); union() { lower(); upper(); } }
