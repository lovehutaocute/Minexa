# Generates loader-info.c from libproot-loader.so symbols (_start & pokedata_workaround).
if(NOT DEFINED LLVM_NM OR NOT EXISTS "${LLVM_NM}")
    message(FATAL_ERROR "llvm-nm not found: ${LLVM_NM}")
endif()
if(NOT DEFINED LOADER_BIN OR NOT EXISTS "${LOADER_BIN}")
    message(FATAL_ERROR "loader binary not found: ${LOADER_BIN}")
endif()
if(NOT DEFINED OUTPUT_FILE)
    message(FATAL_ERROR "OUTPUT_FILE is required")
endif()

execute_process(
    COMMAND "${LLVM_NM}" -n "${LOADER_BIN}"
    OUTPUT_VARIABLE NM_OUT
    RESULT_VARIABLE NM_RC
)
if(NOT NM_RC EQUAL 0)
    message(FATAL_ERROR "llvm-nm failed on ${LOADER_BIN} with exit code ${NM_RC}")
endif()

string(REGEX MATCH "([0-9a-fA-F]+)[ \t]+[Tt][ \t]+_start" _ "${NM_OUT}")
set(START_HEX "${CMAKE_MATCH_1}")
string(REGEX MATCH "([0-9a-fA-F]+)[ \t]+[Tt][ \t]+pokedata_workaround" _ "${NM_OUT}")
set(POKE_HEX "${CMAKE_MATCH_1}")

if(NOT START_HEX OR NOT POKE_HEX)
    message(FATAL_ERROR "Failed to locate _start ('${START_HEX}') or pokedata_workaround ('${POKE_HEX}') in ${NM_OUT}")
endif()

math(EXPR OFFSET_VAL "0x${POKE_HEX} - 0x${START_HEX}")

file(WRITE "${OUTPUT_FILE}"
"#include <unistd.h>\nconst ssize_t offset_to_pokedata_workaround = ${OFFSET_VAL};\n"
)
