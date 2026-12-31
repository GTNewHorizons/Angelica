#version 460 core

#if SLOTS != 0
uniform OUTPUT angelica_clearColors[8];
#endif

#if (SLOTS & 1) != 0
layout(location = 0) out OUTPUT angelica_color0;
#endif
#if (SLOTS & 2) != 0
layout(location = 1) out OUTPUT angelica_color1;
#endif
#if (SLOTS & 4) != 0
layout(location = 2) out OUTPUT angelica_color2;
#endif
#if (SLOTS & 8) != 0
layout(location = 3) out OUTPUT angelica_color3;
#endif
#if (SLOTS & 16) != 0
layout(location = 4) out OUTPUT angelica_color4;
#endif
#if (SLOTS & 32) != 0
layout(location = 5) out OUTPUT angelica_color5;
#endif
#if (SLOTS & 64) != 0
layout(location = 6) out OUTPUT angelica_color6;
#endif
#if (SLOTS & 128) != 0
layout(location = 7) out OUTPUT angelica_color7;
#endif

void main() {
#if (SLOTS & 1) != 0
    angelica_color0 = angelica_clearColors[0];
#endif
#if (SLOTS & 2) != 0
    angelica_color1 = angelica_clearColors[1];
#endif
#if (SLOTS & 4) != 0
    angelica_color2 = angelica_clearColors[2];
#endif
#if (SLOTS & 8) != 0
    angelica_color3 = angelica_clearColors[3];
#endif
#if (SLOTS & 16) != 0
    angelica_color4 = angelica_clearColors[4];
#endif
#if (SLOTS & 32) != 0
    angelica_color5 = angelica_clearColors[5];
#endif
#if (SLOTS & 64) != 0
    angelica_color6 = angelica_clearColors[6];
#endif
#if (SLOTS & 128) != 0
    angelica_color7 = angelica_clearColors[7];
#endif
}
