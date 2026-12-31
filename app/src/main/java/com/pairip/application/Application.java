package com.pairip.application;

/**
 * Host stand-in for the guest's PairIP application class. The guest
 * class loader delegates to the host loader first, so this plain Application
 * shadows the wrapper that would run PairIP's startup VM and license checks.
 */
public class Application extends android.app.Application {
}
