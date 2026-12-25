FW := ../../experiments/03-blink-lora/main/blink_example_main.c
CFLAGS := -O2 -g -Wall -Wno-unused-function -Wno-deprecated-declarations

all: build/node.dylib build/meshsim

build/node.dylib: $(FW) include/sim_esp.h
	@mkdir -p build
	cc $(CFLAGS) -fPIC -shared -undefined dynamic_lookup -Iinclude -o $@ $(FW)

build/meshsim: sim.c tests.c sim.h include/sim_esp.h
	@mkdir -p build
	cc $(CFLAGS) -Iinclude -o $@ sim.c tests.c

SCENARIOS := line store move move_stored reboot timeout detour reconnect noloc lossy admin load directory dirdesk
test: all
	@fail=0; for s in $(SCENARIOS); do ./build/meshsim $$s || fail=1; done; exit $$fail

clean:
	rm -rf build
