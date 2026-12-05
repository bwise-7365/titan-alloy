int pick(int a) {
#ifdef FAST
    if (a > 0) {
#else
    if (a >= 0) {
#endif
        return 1;
    }
    return 0;
}
