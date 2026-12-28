#pragma once
#define PROBE_DOWN 1
#define PROBE_UP 2
#define PROBE_WHEEL 3
#define PROBE_F6 4
#define PROBE_TAB 5
#define PROBE_SPACE 6
#define PROBE_ESC 7
#define PROBE_TEXT 8

// Only send events to the probe window in this process. No global input or clipboard.
int probe_event(int event, double x, double y, double scale);
long long probe_peak_bytes(void);
long long probe_cpu_ns(void);
long long probe_resident_bytes(void);
